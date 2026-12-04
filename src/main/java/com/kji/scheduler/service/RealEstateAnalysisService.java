package com.kji.scheduler.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kji.scheduler.dto.RealEstateAnalysisSearchDto;
import com.kji.scheduler.dto.RealEstateAnalysisSummaryDto;
import com.kji.scheduler.dto.RealEstateExplainResponseDto;
import com.kji.scheduler.dto.RealEstateMonthlyMetricDto;
import com.kji.scheduler.mapper.RealEstateAnalysisMapper;

@Service
public class RealEstateAnalysisService {
	
	private static final List<String> EXPLANATION_FIELDS = List.of(
			"summary", "tradeVolumeTrend", "priceTrend", "combinedInterpretation", "limitations");

	private static final String EXPLANATION_INSTRUCTIONS = """
		아파트 매매 차트를 이미 본 사용자를 위해 수치에서 드러나는 흐름을 한국어로 해설한다.
		summary에는 기간 전체의 특징, tradeVolumeTrend에는 거래량 흐름, priceTrend에는 가격 흐름,
		combinedInterpretation에는 두 지표를 함께 읽을 점, limitations에는 해석 한계를 쓴다.
		각 항목에는 본문만 작성하고 제목이나 마크다운 기호를 넣지 않는다. 근거가 부족한 항목은 그 이유를 짧게 밝힌다.
		앞뒤 같은 길이의 구간 비교가 있으면 그 값을 활용하고, 월별 시계열에서 변곡점 전후의 흐름과
		증가·감소가 이어졌는지 또는 특정 월에 집중됐는지 설명한다. 극값 하나만 나열하지 않는다.
		거래량과 가격이 같은 방향으로 움직였는지, 방향이 엇갈렸는지 수치 근거가 있는 경우 짚는다.
		두 구간의 가격은 '월별 중앙값의 평균'이다. 개별 거래를 합친 구간 중앙값으로 표현하지 않는다.
		가격 단위는 만원/㎡다. 전월 대비는 제공된 변화량만 사용한다. 잠정·미확인 월은 추세 비교에서 제외하고,
		자료가 충분한 기간과 해석 한계를 밝혀라. 관측 가격은 거래된 단지나 면적의 구성에 따라 달라질 수 있다.
		근거가 제한되면 가능한 범위에서 짧게 쓰고, 월별 목록·입력 필드명·수집 시각을 반복하지 않는다.
		지역명, 변동 원인, 전망을 추정하지 않는다. 비교에 쓸 숫자는 입력에서 확인한 값만 제시한다.
		""";

	private final RealEstateAnalysisMapper mapper;
	private final ObjectMapper objectMapper;
	private final OpenAiAnalysisClient aiClient;
	
	public RealEstateAnalysisService(RealEstateAnalysisMapper mapper, ObjectMapper objectMapper, OpenAiAnalysisClient aiClient) {
		this.mapper = mapper;
		this.objectMapper = objectMapper;
		this.aiClient = aiClient;
	}
	
	/**
	 * 계약월별 실거래 지표를 조회하고 빠진 달을 채워 전월 변화량을 계산한다.
	 *
	 * @param filters 시군구 코드와 시작·종료 계약월
	 * @return 조회 조건, 계약월별 지표 및 해설 요청에 사용할 집계 식별자
	 * @throws IllegalArgumentException 시군구 코드 또는 계약월 범위가 올바르지 않은 경우
	 */
	public RealEstateAnalysisSummaryDto getSummary(RealEstateAnalysisSearchDto filters) {
		
		// 1. 시군구 코드와 계약월 범위를 검증한다.
		if (filters == null || filters.getSggCd() == null || !filters.getSggCd().matches("[0-9]{5}")) {
			throw new IllegalArgumentException("시군구 코드는 숫자 5자리여야 합니다.");
		}
		
		YearMonth startMonth = parseMonth(filters.getStartMonth());
		YearMonth endMonth = parseMonth(filters.getEndMonth());
		long interval = ChronoUnit.MONTHS.between(startMonth, endMonth);
		
		if (interval < 0 || interval >= 24) {
			throw new IllegalArgumentException("계약월은 시작월부터 종료월까지 최대 24개월을 조회할 수 있습니다.");
		}
		
		// 2. 실거래 테이블의 월별 지표를 조회한다.
		Map<LocalDate, RealEstateMonthlyMetricDto> monthlyMetrics = new HashMap<>();
		
		List<RealEstateMonthlyMetricDto> metricList = mapper.findMonthlyMetrics(filters.getSggCd(), startMonth.atDay(1), endMonth.atDay(1));
		
		for (RealEstateMonthlyMetricDto metric : metricList) {
		    monthlyMetrics.put(metric.getContractMonth(), metric);
		}
		
		// 3. 빠진 계약월을 채우고 전월 변화량을 계산한다.
		List<RealEstateMonthlyMetricDto> months = new ArrayList<>();
		
		RealEstateMonthlyMetricDto previous = null;
		
		LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
		YearMonth contractMonth = startMonth;
		
		// 조회 시작월부터 종료월까지 순차적으로 처리한다.
		while (contractMonth.compareTo(endMonth) <= 0) {
			
		    LocalDate monthStart = contractMonth.atDay(1);
		    RealEstateMonthlyMetricDto month = monthlyMetrics.get(monthStart);
		    
		    // 3-1. 조회 결과가 없는 계약월은 빈 데이터를 생성한다.
		    if (month == null) {
		        month = new RealEstateMonthlyMetricDto();
		        month.setContractMonth(monthStart);
		    }
		    
		    // 3-2. 계약월 말일로부터 30일이 지나지 않은 데이터는 잠정 집계로 표시한다.
		    if (month.getTradeCount() != null) {
		        LocalDate comparisonDate = contractMonth.atEndOfMonth().plusDays(30);
		        month.setProvisional(today.isBefore(comparisonDate));
		    }
		    
		    // 3-3. 전월과 당월의 데이터가 비교 가능한 경우 변화량을 계산한다.
		    if (isComparable(previous) && isComparable(month)) {
		    	
		        // 거래 건수 변화량을 계산한다.
		        month.setTradeCountChange(month.getTradeCount() - previous.getTradeCount());
		        
		        // 가격 표본이 유효한 경우 가격 중앙값 변화량을 계산한다.
		        if (hasPriceSample(month) && hasPriceSample(previous)) {
		        	
		            BigDecimal price = month.getMedianPricePerSquareMeter();
		            BigDecimal previousPrice = previous.getMedianPricePerSquareMeter();
		            
		            month.setMedianPriceChange(price.subtract(previousPrice));
		        }
		    }
		    
		    // 3-4. 월별 집계 결과를 추가한다.
		    months.add(month);
		    
		    // 3-5. 다음 계약월의 비교 기준을 설정한다.
		    previous = month;
		    
		    // 3-6. 다음 계약월로 이동한다.
		    contractMonth = contractMonth.plusMonths(1);
		}
		
		return new RealEstateAnalysisSummaryDto(filters, months, createSummaryKey(filters, months));
	}
	
	/**
	 * 조회된 월별 집계를 근거로 AI 해설을 생성한다.
	 *
	 * @param summary 화면에서 사용한 실거래 집계
	 * @return 해설 본문과 사용한 모델명
	 * @throws IllegalArgumentException 집계할 적재 데이터가 없는 경우
	 * @throws IllegalStateException AI 해설을 생성하지 못한 경우
	 */
	public RealEstateExplainResponseDto explain(RealEstateAnalysisSummaryDto summary) {
		
		// 1. 적재된 거래 데이터가 존재하는지 확인한다.
		boolean hasTradeData = summary.getMonths().stream().anyMatch(month -> month.getTradeCount() != null);
		
		if (!hasTradeData) {
			throw new IllegalArgumentException("조회 조건에 해당하는 적재 데이터가 없습니다.");
		}
		
		String input;
		
		try {
			// 2. 화면과 같은 월별 집계에서 해설 근거를 생성한다.
			input = objectMapper.writeValueAsString(buildRealEstateEvidence(summary));
			
		} catch (JsonProcessingException e) {
			throw new IllegalStateException("실거래 집계 데이터를 처리하지 못했습니다.", e);
		}
		
		// 3. 구조화된 해설을 생성하고 화면에 전달할 문자열로 조합한다.
		JsonNode explanation = aiClient.generateStructuredOutput(
				EXPLANATION_INSTRUCTIONS, input, "real_estate_explanation", createExplanationSchema());
		
		String answer = formatExplanation(explanation);
		
		return new RealEstateExplainResponseDto(answer, aiClient.getModel());
		
	}
	
	/**
	 * 실거래 해설 응답에 필요한 항목의 JSON 스키마를 생성한다.
	 *
	 * @return 다섯 항목을 필수 문자열로 정의한 JSON 스키마
	 */
	private ObjectNode createExplanationSchema() {
		
		// 1. 정의한 항목만 포함할 수 있도록 응답 객체의 범위를 제한한다.
		ObjectNode schema = objectMapper.createObjectNode();
		
		schema.put("type", "object");
		schema.put("additionalProperties", false);
		
		// 2. 해설 항목별 문자열 타입과 필수 여부를 지정한다.
		ObjectNode properties = schema.putObject("properties");
		ArrayNode required = schema.putArray("required");
		
		for (String field : EXPLANATION_FIELDS) {
			properties.putObject(field).put("type", "string");
			required.add(field);
		}
		
		return schema;
		
	}
	
	/**
	 * 구조화된 해설을 검증하고 기존 화면에 전달할 본문으로 조합한다.
	 *
	 * @param explanation OpenAI 응답에서 읽은 해설 JSON
	 * @return 종합 요약과 항목별 제목 및 본문이 포함된 해설 문자열
	 * @throws IllegalStateException 응답 구조 또는 필수 항목의 값이 올바르지 않은 경우
	 */
	private String formatExplanation(JsonNode explanation) {
		
		// 1. 응답 객체의 필드 수와 각 필수 항목의 값을 검증한다.
		if (!explanation.isObject() || explanation.size() != EXPLANATION_FIELDS.size()) {
			throw new IllegalStateException("AI 해설의 응답 구조가 올바르지 않습니다.");
		}
		
		for (String field : EXPLANATION_FIELDS) {
			
			JsonNode value = explanation.path(field);
			
			if (!value.isTextual() || value.textValue().isBlank()) {
				throw new IllegalStateException("AI 해설에 필요한 항목이 올바르지 않습니다. 항목: " + field);
			}
			
		}
		
		// 2. 기존 answer 필드에서 표시할 순서대로 본문을 조합한다.
		return String.join("\n\n",
				explanation.path("summary").textValue().strip(),
				"거래량 흐름\n" + explanation.path("tradeVolumeTrend").textValue().strip(),
				"가격 흐름\n" + explanation.path("priceTrend").textValue().strip(),
				"함께 읽을 점\n" + explanation.path("combinedInterpretation").textValue().strip(),
				"해석 제한\n" + explanation.path("limitations").textValue().strip());
	}
	
	/**
	 * 월별 시계열, 비교 구간 및 주요 변화가 담긴 해설 근거를 구성한다.
	 *
	 * @param summary 조회된 계약월별 실거래 집계
	 * @return AI 해설 요청에 전달할 근거 객체
	 */
	private ObjectNode buildRealEstateEvidence(RealEstateAnalysisSummaryDto summary) {
		
		List<RealEstateMonthlyMetricDto> months = summary.getMonths();
		List<RealEstateMonthlyMetricDto> comparableMonths = months.stream()
				.filter(month -> month.getTradeCount() != null && !month.isProvisional())
				.toList();
		
		ObjectNode evidence = objectMapper.createObjectNode();
		
		evidence.put("잠정 월 수", months.stream().filter(RealEstateMonthlyMetricDto::isProvisional).count());
		evidence.put("미확인 월 수", months.stream().filter(month -> month.getTradeCount() == null).count());
		evidence.put("비잠정 거래 0건 월 수", comparableMonths.stream().filter(month -> month.getTradeCount() == 0).count());
		
		ArrayNode series = evidence.putArray("월별 흐름");
		
		for (RealEstateMonthlyMetricDto month : months) {
			
			ObjectNode point = series.addObject();
			
			if (month.getTradeCount() == null || month.isProvisional()) {
				point.put("계약월", YearMonth.from(month.getContractMonth()).toString());
				point.put("상태", month.isProvisional() ? "잠정" : "미확인");
				continue;
			}
			
			addRealEstateEvidence(point, month);
			
		}
		
		addPeriodComparison(evidence, comparableMonths);
		
		comparableMonths.stream()
				.filter(month -> month.getTradeCount() > 0)
				.max(Comparator.comparing(RealEstateMonthlyMetricDto::getTradeCount))
				.ifPresent(month -> addRealEstateEvidence(evidence.putObject("비교 가능한 월 중 최다 거래"), month));
		
		comparableMonths.stream()
				.filter(this::hasPriceSample)
				.filter(month -> month.getMedianPriceChange() != null && month.getMedianPriceChange().signum() != 0)
				.max(Comparator.comparing(month -> month.getMedianPriceChange().abs()))
				.ifPresent(month -> addRealEstateEvidence(evidence.putObject("전월 가격 중앙값 변화 폭이 가장 큰 달"), month));
		
		return evidence;
		
	}
	
	/**
	 * 계약월의 거래량과 비교에 사용할 수 있는 가격 지표를 근거에 추가한다.
	 *
	 * @param evidence 월별 지표를 추가할 근거 객체
	 * @param month 해설에 사용할 계약월의 지표
	 */
	private void addRealEstateEvidence(ObjectNode evidence, RealEstateMonthlyMetricDto month) {
		
		evidence.put("계약월", YearMonth.from(month.getContractMonth()).toString());
		evidence.put("거래 건수", month.getTradeCount());
		
		if (month.getTradeCountChange() != null) {
			evidence.put("전월 대비 거래 건수 변화", month.getTradeCountChange());
		}
		
		if (month.getPriceSampleCount() != null) {
			evidence.put("가격 표본 수", month.getPriceSampleCount());
		}
		
		if (hasPriceSample(month)) {
			evidence.put("㎡당 가격 중앙값", month.getMedianPricePerSquareMeter());
			if (month.getMedianPriceChange() != null) {
				evidence.put("전월 대비 ㎡당 가격 중앙값 변화", month.getMedianPriceChange());
			}
		}
		
	}
	
	/**
	 * 앞뒤에서 같은 길이의 연속 구간을 골라 비교 근거를 추가한다.
	 *
	 * @param evidence 구간 지표를 추가할 근거 객체
	 * @param months 계약월 순으로 정렬한 비교 가능 월 목록
	 */
	private void addPeriodComparison(ObjectNode evidence, List<RealEstateMonthlyMetricDto> months) {
		
		int window = Math.min(3, months.size() / 2);
		
		if (window < 2) {
			return;
		}
		
		List<RealEstateMonthlyMetricDto> earlier = months.subList(0, window);
		List<RealEstateMonthlyMetricDto> later = months.subList(months.size() - window, months.size());
		
		if (!isConsecutive(earlier) || !isConsecutive(later)) {
			return;
		}
		
		boolean comparePrices = earlier.stream().allMatch(this::hasPriceSample)
				&& later.stream().allMatch(this::hasPriceSample);
		ObjectNode periods = evidence.putObject("같은 길이의 두 구간 비교");
		addPeriodMetrics(periods.putObject("앞 구간"), earlier, comparePrices);
		addPeriodMetrics(periods.putObject("뒤 구간"), later, comparePrices);
		
	}

	/**
	 * 비교 구간의 계약월이 이어져 있는지 확인한다.
	 *
	 * @param months 계약월 순으로 정렬된 비어 있지 않은 구간
	 * @return 첫 달부터 마지막 달까지 빠진 계약월이 없으면 true
	 */
	private boolean isConsecutive(List<RealEstateMonthlyMetricDto> months) {
		
		YearMonth start = YearMonth.from(months.get(0).getContractMonth());
		YearMonth end = YearMonth.from(months.get(months.size() - 1).getContractMonth());
		
		return start.plusMonths(months.size() - 1L).equals(end);
	}
	
	/**
	 * 구간의 계약월 범위와 거래 합계를 추가하고 조건에 따라 월별 가격 중앙값의 평균을 계산한다.
	 *
	 * @param period 구간 지표를 추가할 근거 객체
	 * @param months 계산할 계약월 목록
	 * @param comparePrices 가격 중앙값의 평균을 추가할지 여부
	 */
	private void addPeriodMetrics(ObjectNode period, List<RealEstateMonthlyMetricDto> months, boolean comparePrices) {
		
		period.put("시작월", YearMonth.from(months.get(0).getContractMonth()).toString());
		period.put("종료월", YearMonth.from(months.get(months.size() - 1).getContractMonth()).toString());
		period.put("거래 건수 합계", months.stream().mapToLong(RealEstateMonthlyMetricDto::getTradeCount).sum());
		
		if (comparePrices) {
			BigDecimal total = months.stream().map(RealEstateMonthlyMetricDto::getMedianPricePerSquareMeter)
					.reduce(BigDecimal.ZERO, BigDecimal::add);
			period.put("㎡당 월별 가격 중앙값의 평균", total.divide(BigDecimal.valueOf(months.size()), 2, RoundingMode.HALF_UP));
		}
		
	}
	
	/**
	 * 입력한 계약월을 검증하고 연월로 변환한다.
	 *
	 * @param value YYYY-MM 형식의 계약월
	 * @return 변환한 계약월
	 * @throws IllegalArgumentException 형식이 맞지 않거나 존재하지 않는 계약월인 경우
	 */
	private YearMonth parseMonth(String value) {
		
		if (value == null || !value.matches("[1-9][0-9]{3}-[0-9]{2}")) {
			throw new IllegalArgumentException("계약월은 YYYY-MM 형식이어야 합니다.");
		}
		
		try {
			return YearMonth.parse(value);
		} catch (DateTimeParseException e) {
			throw new IllegalArgumentException("계약월 값이 올바르지 않습니다.", e);
		}
		
	}
	
	/**
	 * 월별 거래 건수를 전월 비교에 사용할 수 있는지 확인한다.
	 *
	 * @param month 확인할 계약월의 지표
	 * @return 거래 건수가 확인됐고 잠정 월이 아니면 true
	 */
	private boolean isComparable(RealEstateMonthlyMetricDto month) {
		return month != null && month.getTradeCount() != null && !month.isProvisional();
	}
	
	/**
	 * 가격 중앙값을 비교할 표본이 충분한지 확인한다.
	 *
	 * @param month 확인할 계약월의 지표
	 * @return 가격 중앙값이 있고 가격 표본이 10건 이상이면 true
	 */
	private boolean hasPriceSample(RealEstateMonthlyMetricDto month) {
		return month.getMedianPricePerSquareMeter() != null && month.getPriceSampleCount() != null
				&& month.getPriceSampleCount() >= 10;
	}
	
	/**
	 * 조회 조건과 월별 지표를 해시해 조회와 해설에 사용할 집계 식별자를 생성한다.
	 *
	 * @param filters 월별 집계에 적용한 조회 조건
	 * @param months 계약월 순서대로 정렬한 월별 지표
	 * @return SHA-256 집계 식별자의 16진수 문자열
	 * @throws IllegalStateException 집계를 직렬화하거나 해시할 수 없는 경우
	 */
	private String createSummaryKey(RealEstateAnalysisSearchDto filters, List<RealEstateMonthlyMetricDto> months) {
		
	    try {
	    	
	        // 1. 조회 조건과 월별 집계 데이터를 직렬화한다.
	        byte[] data = objectMapper.writeValueAsBytes(List.of(filters, months));
	        
	        // 2. SHA-256 해시 알고리즘을 생성한다.
	        MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
	        
	        // 3. 집계 데이터의 해시값을 생성한다.
	        byte[] hash = messageDigest.digest(data);
	        
	        // 4. 해시값을 16진수 문자열로 변환한다.
	        return HexFormat.of().formatHex(hash);
	        
	    } catch (JsonProcessingException | NoSuchAlgorithmException e) {
	        throw new IllegalStateException("집계 기준을 생성하지 못했습니다.", e);
	    }
	    
	}
	
}

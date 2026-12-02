package com.kji.scheduler.service;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kji.scheduler.dto.RealEstateAnalysisSearchDto;
import com.kji.scheduler.dto.RealEstateAnalysisSummaryDto;
import com.kji.scheduler.dto.RealEstateMonthlyMetricDto;
import com.kji.scheduler.mapper.RealEstateAnalysisMapper;

@Service
public class RealEstateAnalysisService {
	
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
	public Map<String, String> explain(RealEstateAnalysisSummaryDto summary) {
		
		if (summary.getMonths().stream().noneMatch(month -> month.getTradeCount() != null)) {
			throw new IllegalArgumentException("조회 조건에 해당하는 적재 데이터가 없습니다.");
		}
		
		return Map.of("answer", aiClient.explainRealEstate(summary), "model", aiClient.getModel());
		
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
			byte[] data = objectMapper.writeValueAsBytes(List.of(filters, months));
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
		} catch (JsonProcessingException | NoSuchAlgorithmException e) {
			throw new IllegalStateException("집계 기준을 생성하지 못했습니다.", e);
		}
		
	}
	
}

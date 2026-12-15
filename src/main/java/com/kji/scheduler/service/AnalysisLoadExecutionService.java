package com.kji.scheduler.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kji.scheduler.dto.AnalysisLoadColumnValueDto;
import com.kji.scheduler.dto.AnalysisLoadRequestParamDto;
import com.kji.scheduler.dto.AnalysisLoadSourceDto;
import com.kji.scheduler.dto.AnalysisModelFieldDto;
import com.kji.scheduler.dto.AnalysisModelRequestDto;
import com.kji.scheduler.dto.AnalysisTargetColumnDto;
import com.kji.scheduler.mapper.AnalysisLoadMapper;
import com.kji.scheduler.mapper.AnalysisModelMapper;

@Service
public class AnalysisLoadExecutionService {
	
	private static final Set<String> CONVERT_TYPES = Set.of(
			"DIRECT",
			"NUMBER_NORMALIZE",
			"DATE_PARSE");
	
	private static final Set<String> NUMBER_TYPES = Set.of(
			"smallint",
			"integer",
			"bigint",
			"numeric",
			"decimal");
	
	private final AnalysisLoadMapper loadMapper;
	private final AnalysisModelMapper modelMapper;
	private final AnalysisModelService modelService;
	private final ObjectMapper objectMapper;
	private final AnalysisTargetTablePolicy targetTablePolicy;
	
	public AnalysisLoadExecutionService(
			AnalysisLoadMapper loadMapper,
			AnalysisModelMapper modelMapper,
			AnalysisModelService modelService,
			ObjectMapper objectMapper,
			AnalysisTargetTablePolicy targetTablePolicy) {
		this.loadMapper = loadMapper;
		this.modelMapper = modelMapper;
		this.modelService = modelService;
		this.objectMapper = objectMapper;
		this.targetTablePolicy = targetTablePolicy;
	}
	
	/**
	 * 선점한 적재 작업을 실행하고 업무 테이블에 데이터를 저장한다.
	 * 적재 데이터 저장과 SUCCESS 상태 변경은 하나의 트랜잭션으로 처리한다.
	 *
	 * @param analysisLoadSourceId 적재 작업 식별자
	 */
	@Transactional
	public void executeLoad(Long analysisLoadSourceId) {
		
		// 1. 선점한 적재 작업과 가공 결과를 조회한다.
		AnalysisLoadSourceDto source = loadMapper.findAnalysisLoadSource(analysisLoadSourceId);
		
		if (source == null || !"RUNNING".equals(source.getStatus())) {
			throw new IllegalStateException("실행 가능한 데이터 적재 작업을 찾을 수 없습니다.");
		}
		
		// 2. 적재 대상 테이블이 허용된 테이블인지 확인한다.
		String targetSchema = source.getTargetSchema();
		String targetTable = source.getTargetTable();
		
		targetTablePolicy.validate(targetSchema, targetTable);
		
		String target = AnalysisTargetTablePolicy.qualifiedName(targetSchema, targetTable);
		
		// 3. 작업에 확정된 모델 버전과 필드 매핑을 조회한다.
		AnalysisModelRequestDto modelDetail = modelService.getAnalysisModelVersionDetail(
				source.getAnalysisModelId(),
				source.getAnalysisModelVersionId());
		
		List<AnalysisModelFieldDto> fields = modelDetail.getFields();
		
		if (fields == null || fields.isEmpty()) {
			throw new IllegalStateException("적재 모델 필드 매핑 정보가 없습니다.");
		}
		
		// 4. 실제 업무 테이블의 컬럼 정보를 조회한다.
		List<AnalysisTargetColumnDto> columns = modelMapper.findTargetColumnList(targetSchema, targetTable);
		
		if (columns == null || columns.isEmpty()) {
			throw new IllegalStateException("적재 대상 테이블 컬럼 정보를 찾을 수 없습니다.");
		}
		
		Map<String, AnalysisTargetColumnDto> columnMap = new HashMap<>();
		
		for (AnalysisTargetColumnDto column : columns) {
			columnMap.put(column.getColumnName(), column);
		}
		
		// 5. 필드 매핑 및 DB 필수 컬럼을 검증한다.
		validateFieldMappings(fields, columns, columnMap);
		
		// 6. 저장된 가공 결과 JSON을 파싱한다.
		JsonNode result;
		
		try {
			result = objectMapper.readTree(source.getResultData());

		} catch (JsonProcessingException e) {
			throw new IllegalArgumentException("가공 결과 JSON 형식이 올바르지 않습니다.", e);
		}
		
		if (result == null || (!result.isObject() && !result.isArray())) {
			throw new IllegalArgumentException("가공 결과는 JSON 객체 또는 배열이어야 합니다.");
		}
		
		// 7. 단일 객체와 배열을 동일한 적재 흐름으로 처리한다.
		List<JsonNode> items = new ArrayList<>();
		
		if (result.isArray()) {
			result.forEach(items::add);
		} else {
			items.add(result);
		}
		
		// 8. 각 가공 결과를 변환하여 업무 테이블에 저장한다.
		int loadedCount = 0;
		
		for (int i = 0; i < items.size(); i++) {
			JsonNode item = items.get(i);
			
			if (item == null || !item.isObject()) {
				throw new IllegalArgumentException("가공 결과 항목은 JSON 객체여야 합니다. sourceItemNo: " + i);
			}
			
			List<AnalysisLoadColumnValueDto> values = new ArrayList<>();
			
			for (AnalysisModelFieldDto field : fields) {
				String targetColumn = field.getTargetColumn();
				String sourceField = field.getSourceFields().get(0);
				
				AnalysisTargetColumnDto column = columnMap.get(targetColumn);
				JsonNode sourceValue = item.get(sourceField);
				
				// 9. 매핑 설정과 DB 컬럼 타입을 기준으로 값을 변환한다.
				Object value = convertValue(sourceValue, field, column);
				
				if (value == null && ("Y".equals(field.getRequiredYn()) || Boolean.TRUE.equals(column.getRequired()))) {
					throw new IllegalArgumentException("필수 적재 값이 없습니다. sourceItemNo: " + i + ", targetColumn: " + targetColumn);
				}
				
				values.add(new AnalysisLoadColumnValueDto(targetColumn, value));
			}
			
			// 10. 변환된 한 건을 업무 테이블에 저장한다.
			if (loadMapper.insertLoadRow(target, analysisLoadSourceId, i, values) != 1) {
				throw new IllegalStateException("분석 데이터 저장에 실패했습니다. sourceItemNo: " + i);
			}
			
			loadedCount++;
		}
		
		// 11. 범위 교체 모델이면 이 적재의 범위 키와 실행 묶음을 기록하고,
		//     같은 원본을 먼저 적재한 적재분(모델 버전을 바꿔 다시 적재한 경우)을 바로 교체한다.
		if ("REPLACE_SCOPE".equals(source.getLoadStrategy())) {
			recordLoadScope(source);
			replacePreviousLoadsOfRawData(source, target);
		}
		
		// 12. 전체 저장 성공 후 적재 건수와 상태를 변경한다.
		if (loadMapper.markLoadSuccess(analysisLoadSourceId, loadedCount) != 1) {
			throw new IllegalStateException("적재 작업 성공 상태 변경에 실패했습니다.");
		}
		
	}
	
	/**
	 * 원본 요청 파라미터에서 모델의 범위 파라미터 값을 골라 범위 키를 만들고,
	 * 이어서 실행을 묶은 실행 묶음 ID와 함께 적재 단위에 저장한다.
	 *
	 * @param source 실행 중인 적재 작업
	 */
	private void recordLoadScope(AnalysisLoadSourceDto source) {
		
		// 1. 모델의 범위 파라미터 이름을 조회한다.
		List<String> scopeParams = modelMapper.findAnalysisModelScopeParams(source.getAnalysisModelId());
		
		if (scopeParams == null || scopeParams.isEmpty()) {
			throw new IllegalStateException("범위 교체 적재 모델에 범위 파라미터가 없습니다.");
		}
		
		// 2. 원본 요청과 실행 정보가 있는지 확인한다.
		if (source.getRequestId() == null || source.getExecutionId() == null) {
			throw new IllegalStateException("원본 요청 정보가 없어 적재 범위를 확인할 수 없습니다.");
		}
		
		// 3. 원본 요청 파라미터에서 범위 키를 만든다.
		String scopeKey = buildScopeKey(scopeParams, loadMapper.findRequestParams(source.getRequestId()));
		
		// 4. 이어서 실행은 원본 실행과 같은 실행 묶음으로 저장한다.
		String scopeChainId = loadMapper.findExecutionChainRootId(source.getExecutionId());
		
		if (scopeChainId == null) {
			scopeChainId = source.getExecutionId();
		}
		
		if (loadMapper.updateLoadScope(source.getAnalysisLoadSourceId(), scopeKey, hashScopeKey(scopeKey), scopeChainId) != 1) {
			throw new IllegalStateException("적재 범위 저장에 실패했습니다.");
		}
	}
	
	/**
	 * 같은 원본을 이 모델로 먼저 적재한 적재분의 업무 테이블 행을 삭제하고 교체됨으로 표시한다.
	 * 받은 데이터가 같은 원본을 다시 적재한 것이므로 완료 여부를 따지지 않고 이번 적재로 바로 교체한다.
	 *
	 * @param source 실행 중인 적재 작업
	 * @param target 검증 후 따옴표로 감싼 대상 테이블 이름
	 */
	private void replacePreviousLoadsOfRawData(AnalysisLoadSourceDto source, String target) {
		
		List<Long> previousIds = loadMapper.findPreviousLoadsOfRawData(
				source.getAnalysisModelId(),
				source.getRawDataId(),
				source.getAnalysisLoadSourceId());
		
		for (Long previousId : previousIds) {
			loadMapper.deleteLoadRowsByLoadSource(target, previousId);
			
			if (loadMapper.markLoadReplaced(previousId, source.getAnalysisLoadSourceId()) != 1) {
				throw new IllegalStateException("이전 적재 교체 표시에 실패했습니다. analysisLoadSourceId: " + previousId);
			}
		}
	}
	
	/**
	 * 범위 파라미터 값을 이름순으로 정렬한 JSON 객체 문자열로 범위 키를 만든다.
	 * 같은 이름의 요청 파라미터가 여러 개면 앞의 값(Query 우선)을 사용한다.
	 *
	 * @param scopeParams 모델의 범위 파라미터 이름
	 * @param requestParams 원본 요청 파라미터
	 * @return 범위 키
	 */
	static String buildScopeKey(List<String> scopeParams, List<AnalysisLoadRequestParamDto> requestParams) {
		
		// 1. 원본 요청 파라미터를 이름별로 정리한다.
		Map<String, String> paramValues = new HashMap<>();
		
		for (AnalysisLoadRequestParamDto param : requestParams) {
			paramValues.putIfAbsent(param.getParamName(), param.getParamValue());
		}
		
		// 2. 범위 파라미터를 이름순으로 정렬한다.
		Map<String, String> scopeValues = new TreeMap<>();
		
		for (String paramName : scopeParams) {
			if (!paramValues.containsKey(paramName)) {
				throw new IllegalStateException("원본 요청에 적재 범위 파라미터가 없습니다: " + paramName);
			}
			
			scopeValues.put(paramName, paramValues.get(paramName));
		}
		
		// 3. 이름순 JSON 객체로 만든다. 범위 채우기 SQL과 같은 문자열이 되도록 직접 작성한다.
		StringBuilder scopeKey = new StringBuilder("{");
		
		for (Map.Entry<String, String> entry : scopeValues.entrySet()) {
			if (scopeKey.length() > 1) {
				scopeKey.append(',');
			}
			
			scopeKey.append(toJsonString(entry.getKey())).append(':').append(toJsonString(entry.getValue()));
		}
		
		return scopeKey.append('}').toString();
	}
	
	/**
	 * 문자열을 JSON 문자열 값으로 변환한다. PostgreSQL to_json(text)과 같은 규칙으로 이스케이프한다.
	 *
	 * @param value 원본 문자열
	 * @return JSON 문자열 값. null이면 null
	 */
	static String toJsonString(String value) {
		
		if (value == null) {
			return "null";
		}
		
		StringBuilder json = new StringBuilder(value.length() + 2).append('"');
		
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			
			switch (c) {
				case '"' -> json.append("\\\"");
				case '\\' -> json.append("\\\\");
				case '\b' -> json.append("\\b");
				case '\f' -> json.append("\\f");
				case '\n' -> json.append("\\n");
				case '\r' -> json.append("\\r");
				case '\t' -> json.append("\\t");
				default -> {
					if (c < 0x20) {
						json.append(String.format("\\u%04x", (int) c));
					} else {
						json.append(c);
					}
				}
			}
		}
		
		return json.append('"').toString();
	}
	
	/**
	 * 범위 키(UTF-8)의 SHA-256 값을 소문자 16진수로 만든다.
	 *
	 * @param scopeKey 범위 키
	 * @return 64자리 16진수 해시
	 */
	static String hashScopeKey(String scopeKey) {
		
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(scopeKey.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
		}
	}
	
	/**
	 * 모델의 필드 매핑 및 대상 테이블의 필수 컬럼 설정을 검증한다.
	 *
	 * @param fields 모델 버전별 필드 매핑
	 * @param columns 대상 테이블 컬럼 정보
	 * @param columnMap 대상 컬럼명별 메타데이터
	 */
	private void validateFieldMappings(
			List<AnalysisModelFieldDto> fields,
			List<AnalysisTargetColumnDto> columns,
			Map<String, AnalysisTargetColumnDto> columnMap) {
		
		// 1. 매핑된 컬럼의 중복 여부를 관리한다.
		Set<String> mappedColumns = new HashSet<>();
		
		// 2. DB에 존재하는 일반 컬럼만 매핑하도록 검증한다.
		for (AnalysisModelFieldDto field : fields) {
			String targetColumn = field.getTargetColumn();
			
			if (targetColumn == null
					|| !targetColumn.matches("[a-z][a-z0-9_]*")
					|| AnalysisTargetTablePolicy.LOAD_MANAGED_COLUMNS.contains(targetColumn)
					|| !columnMap.containsKey(targetColumn)
					|| Boolean.TRUE.equals(columnMap.get(targetColumn).getSystemManaged())
					|| !mappedColumns.add(targetColumn)) {
				throw new IllegalArgumentException("허용되지 않거나 중복된 매핑 컬럼입니다: " + targetColumn);
			}
			
			// 3. 현재 지원하는 단일 원본 필드 매핑인지 검증한다.
			List<String> sourceFields = field.getSourceFields();
			
			if (sourceFields == null || sourceFields.size() != 1 || sourceFields.get(0) == null || sourceFields.get(0).isBlank()) {
				throw new IllegalArgumentException("원본 필드는 한 개여야 합니다. targetColumn: " + targetColumn);
			}
			
			// 4. 지원하는 적재 변환 방식인지 검증한다.
			if (!CONVERT_TYPES.contains(field.getConvertType())) {
				throw new IllegalArgumentException("지원하지 않는 적재 변환 방식입니다: " + field.getConvertType());
			}
		}
		
		// 5. 업무 테이블의 필수 컬럼이 모두 매핑되어 있는지 확인한다.
		for (AnalysisTargetColumnDto column : columns) {
			if (Boolean.TRUE.equals(column.getRequired())
					&& !Boolean.TRUE.equals(column.getSystemManaged())
					&& !mappedColumns.contains(column.getColumnName())) {
				throw new IllegalArgumentException("필수 DB 컬럼 매핑이 없습니다: " + column.getColumnName());
			}
		}
		
	}
	
	/**
	 * 가공 결과의 값을 적재 모델 설정과 DB 컬럼 타입에 맞게 변환한다.
	 *
	 * @param node 원본 JSON 값
	 * @param field 적재 모델 필드 매핑
	 * @param column 대상 DB 컬럼 정보
	 * @return DB 저장에 사용할 값
	 */
	private Object convertValue(JsonNode node, AnalysisModelFieldDto field, AnalysisTargetColumnDto column) {
		
		// 1. NULL 또는 빈 값을 확인한다.
		if (node == null || node.isNull()) {
			return null;
		}
		
		if (!node.isValueNode() || node.isBoolean()) {
			throw new IllegalArgumentException("지원하지 않는 원본 값 형식입니다: " + field.getTargetColumn());
		}
		
		String value = node.asText();
		
		if (value.isBlank()) {
			return null;
		}
		
		String convertType = field.getConvertType();
		String dataType = column.getDataType().toLowerCase(Locale.ROOT);
		
		// 2. DATE_PARSE는 지정된 입력 형식으로 DATE 값을 생성한다.
		if ("DATE_PARSE".equals(convertType)) {
			if (!"date".equals(dataType)) {
				throw new IllegalArgumentException("DATE_PARSE는 DATE 타입 컬럼에서만 사용할 수 있습니다.");
			}
			
			if (field.getConvertFormat() == null || field.getConvertFormat().isBlank()) {
				throw new IllegalArgumentException("날짜 변환 형식이 없습니다. targetColumn: " + field.getTargetColumn());
			}
			
			DateTimeFormatter formatter = DateTimeFormatter.ofPattern(field.getConvertFormat());
			
			return LocalDate.parse(value.trim(), formatter);
		}
		
		// 3. NUMBER_NORMALIZE는 숫자 컬럼의 쉼표와 공백을 제거한다.
		if ("NUMBER_NORMALIZE".equals(convertType)) {
			if (!NUMBER_TYPES.contains(dataType)) {
				throw new IllegalArgumentException("NUMBER_NORMALIZE는 숫자 컬럼에서만 사용할 수 있습니다.");
			}
			
			value = value.replace(",", "").replaceAll("\\s+", "");
		}
		
		// 4. 대상 DB 컬럼 타입에 맞는 Java 값으로 변환한다.
		switch (dataType) {
			case "smallint":
				return new BigDecimal(value.trim()).shortValueExact();
				
			case "integer":
				return new BigDecimal(value.trim()).intValueExact();
				
			case "bigint":
				return new BigDecimal(value.trim()).longValueExact();
				
			case "numeric":
			case "decimal":
				return new BigDecimal(value.trim());
				
			case "date":
				return LocalDate.parse(value.trim());
				
			case "character varying":
			case "character":
			case "text":
				return value;
				
			default:
				throw new IllegalArgumentException("지원하지 않는 적재 대상 컬럼 타입입니다: " + dataType);
		}
		
	}
	
}
package com.kji.scheduler.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.kji.scheduler.dto.AnalysisTargetTableDto;
import com.kji.scheduler.mapper.AnalysisModelMapper;

/**
 * 데이터 적재 대상 업무 테이블의 허용 규칙을 관리한다.
 *
 * 설정한 스키마(analysis.load.target-schemas)에 있는 일반 테이블 중
 * 적재 관리 컬럼(analysis_load_source_id, source_item_no)을 가진 테이블만 적재 대상으로 허용한다.
 * 모델 등록 검증, 대상 컬럼 조회, 적재 실행이 모두 이 규칙을 사용한다.
 */
@Component
public class AnalysisTargetTablePolicy {
	
	/**
	 * 적재 시스템이 직접 채우는 컬럼. 필드 매핑 대상에서 제외한다.
	 */
	public static final Set<String> LOAD_MANAGED_COLUMNS = Set.of(
			"analysis_load_source_id",
			"source_item_no",
			"created_at");
	
	private static final Pattern IDENTIFIER = Pattern.compile("[a-z_][a-z0-9_]*");
	
	private final AnalysisModelMapper mapper;
	private final List<String> targetSchemas;
	
	public AnalysisTargetTablePolicy(
			AnalysisModelMapper mapper,
			@Value("${analysis.load.target-schemas:public}") List<String> targetSchemas) {
		this.mapper = mapper;
		this.targetSchemas = normalizeSchemas(targetSchemas);
	}
	
	/**
	 * 적재 대상으로 선택할 수 있는 테이블 목록을 조회한다.
	 *
	 * @return 스키마와 테이블 이름순 목록
	 */
	public List<AnalysisTargetTableDto> findTargetTables() {
		
		// 1. 허용 스키마가 없으면 선택할 수 있는 테이블도 없다.
		if (targetSchemas.isEmpty()) {
			return List.of();
		}
		
		// 2. 적재 관리 컬럼을 가진 테이블 중 이름 규칙에 맞는 테이블만 반환한다.
		return mapper.findLoadTargetTables(targetSchemas, null, null).stream()
				.filter(table -> isIdentifier(table.getTargetSchema()) && isIdentifier(table.getTargetTable()))
				.toList();
	}
	
	/**
	 * 적재 대상으로 허용된 테이블인지 확인한다.
	 *
	 * @param targetSchema 소문자로 정리된 스키마 이름
	 * @param targetTable 소문자로 정리된 테이블 이름
	 * @throws IllegalArgumentException 허용되지 않은 테이블인 경우
	 */
	public void validate(String targetSchema, String targetTable) {
		
		// 1. 이름 형식과 허용 스키마를 확인한다.
		if (!isIdentifier(targetSchema) || !isIdentifier(targetTable) || !targetSchemas.contains(targetSchema)) {
			throw new IllegalArgumentException("허용되지 않은 적재 대상 테이블입니다.");
		}
		
		// 2. 실제 DB에 적재 관리 컬럼을 가진 테이블로 존재하는지 확인한다.
		if (mapper.findLoadTargetTables(targetSchemas, targetSchema, targetTable).isEmpty()) {
			throw new IllegalArgumentException("허용되지 않은 적재 대상 테이블입니다.");
		}
	}
	
	/**
	 * 검증된 스키마와 테이블 이름을 SQL에 넣을 수 있도록 따옴표로 감싼다.
	 *
	 * @param targetSchema 스키마 이름
	 * @param targetTable 테이블 이름
	 * @return "schema"."table" 형식의 이름
	 */
	public static String qualifiedName(String targetSchema, String targetTable) {
		return quoteIdentifier(targetSchema) + "." + quoteIdentifier(targetTable);
	}
	
	/**
	 * SQL 식별자를 따옴표로 감싼다.
	 *
	 * @param identifier 식별자
	 * @return 따옴표로 감싼 식별자
	 */
	public static String quoteIdentifier(String identifier) {
		return "\"" + identifier.replace("\"", "\"\"") + "\"";
	}
	
	private boolean isIdentifier(String value) {
		return value != null && value.length() <= 63 && IDENTIFIER.matcher(value).matches();
	}
	
	private List<String> normalizeSchemas(List<String> schemas) {
		
		List<String> result = new ArrayList<>();
		
		if (schemas == null) {
			return result;
		}
		
		for (String schema : schemas) {
			String name = schema == null ? "" : schema.trim().toLowerCase(Locale.ROOT);
			
			if (isIdentifier(name) && !result.contains(name)) {
				result.add(name);
			}
		}
		
		return List.copyOf(result);
	}
	
}

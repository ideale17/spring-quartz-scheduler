package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 데이터 적재 대상으로 선택할 수 있는 업무 테이블 정보를 담는다.
 */
@Data
public class AnalysisTargetTableDto {
	
	private String targetSchema;
	private String targetTable;
	private String description;
	
}

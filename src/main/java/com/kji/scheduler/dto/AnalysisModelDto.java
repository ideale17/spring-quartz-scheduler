
package com.kji.scheduler.dto;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import lombok.Data;

/**
 * 데이터 적재 모델의 기본 정보를 담는다.
 */
@Data
public class AnalysisModelDto {
	
	private Long analysisModelId;
	private String modelName;
	private String description;
	private String targetSchema;
	private String targetTable;
	private String enabled;
	private Integer currentVersion;
	private String loadStrategy;
	private List<String> scopeParams = new ArrayList<>();
	private Long transformRuleId;
	private Integer transformRuleVersionNo;
	private LocalDateTime createdAt;
	private LocalDateTime updatedAt;
	
}

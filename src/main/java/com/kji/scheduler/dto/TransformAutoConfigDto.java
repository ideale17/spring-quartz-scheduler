
package com.kji.scheduler.dto;

import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;

import lombok.Data;

/**
 * External API 자동 가공 규칙 연결 설정을 담는다.
 */
@Data
public class TransformAutoConfigDto {
	
	private Long autoConfigId;
	private Long externalApiId;
	private Long transformRuleId;
	private Long transformRuleVersionId;
	private String ruleName;
	private Integer currentVersion;
	private String ruleEnabled;
	private String enabled;
	private Long analysisModelId;
	@JsonIgnore
	private boolean analysisModelIdSpecified;
	private String analysisModelName;
	private String analysisModelEnabled;
	private Long analysisModelVersionId;
	private Integer analysisModelVersionNo;
	private Long analysisModelTransformRuleVersionId;
	private Integer analysisModelTransformRuleVersionNo;
	private LocalDateTime createdAt;
	private LocalDateTime updatedAt;

	@JsonSetter
	public void setAnalysisModelId(Long analysisModelId) {
		this.analysisModelId = analysisModelId;
		this.analysisModelIdSpecified = true;
	}
	
}

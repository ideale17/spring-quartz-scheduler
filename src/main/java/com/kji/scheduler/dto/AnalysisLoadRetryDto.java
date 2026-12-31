package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 재적재할 작업과 적재 모델의 현재 버전 정보를 담는다.
 */
@Data
public class AnalysisLoadRetryDto {
	
	private Long analysisLoadSourceId;
	private String status;
	private Long rawDataId;
	private Long transformResultId;
	private Long analysisModelId;
	private String modelName;
	private String modelEnabled;
	private Long analysisModelVersionId;
	private Long transformRuleVersionId;
	private Integer transformRuleVersionNo;
	private Long currentModelVersionId;
	private Integer currentModelVersionNo;
	private Long currentTransformRuleVersionId;
	private Integer currentTransformRuleVersionNo;
	
}

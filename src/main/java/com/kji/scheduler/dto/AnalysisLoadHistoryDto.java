package com.kji.scheduler.dto;

import java.time.LocalDateTime;

import lombok.Data;

/**
 * 적재 실행 이력의 적재 작업 한 건을 담는다.
 */
@Data
public class AnalysisLoadHistoryDto {
	
	private Long analysisLoadSourceId;
	private Long transformResultId;
	private Long rawDataId;
	private Long externalApiId;
	private String apiName;
	private Long analysisModelId;
	private String modelName;
	private Integer modelVersionNo;
	private Integer currentModelVersionNo;
	private Integer retryModelVersionNo;
	private String reloadedYn;
	private String loadMode;
	private String status;
	private Integer loadedCount;
	private String errorMessage;
	private LocalDateTime processedAt;
	private String scopeKey;
	private LocalDateTime replacedAt;
	private Long replacedByLoadSourceId;
	
}

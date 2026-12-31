package com.kji.scheduler.dto;

import java.time.LocalDateTime;

import lombok.Data;

/**
 * 가공 결과 목록의 가공 작업 한 건과 성공한 경우의 결과 정보를 담는다.
 */
@Data
public class TransformResultListDto {
	
	private Long transformResultId;
	private Long transformTaskId;
	private Long rawDataId;
	private Long externalApiId;
	private String apiName;
	private Long transformRuleId;
	private String ruleName;
	private Integer versionNo;
	private Integer currentVersionNo;
	private String dataFormat;
	private String status;
	private String requestType;
	private String errorMessage;
	private String reprocessedYn;
	private LocalDateTime processedAt;
	private LocalDateTime createdAt;
	
}
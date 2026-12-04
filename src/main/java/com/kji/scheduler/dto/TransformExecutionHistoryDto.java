package com.kji.scheduler.dto;

import java.time.LocalDateTime;

import lombok.Data;

/**
 * 가공 작업 한 건의 상태, 처리 시각 및 실패 사유를 담는다.
 */
@Data
public class TransformExecutionHistoryDto {
	private Long transformTaskId;
	private Long rawDataId;
	private String apiName;
	private String ruleName;
	private Integer versionNo;
	private String status;
	private String errorMessage;
	private LocalDateTime createdAt;
	private LocalDateTime startedAt;
	private LocalDateTime finishedAt;
	private LocalDateTime activityAt;
}

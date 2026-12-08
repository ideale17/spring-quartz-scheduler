package com.kji.scheduler.dto;

import java.time.LocalDateTime;

import lombok.Data;

/**
 * 자동 가공 또는 적재 작업의 등록 요청과 처리 상태를 담는다.
 */
@Data
public class AutoTaskRegistrationDto {
	
	private Long registrationId;
	private String registrationType;
	
	private Long rawDataId;
	private Long transformRuleVersionId;
	private Long transformResultId;
	private Long analysisModelVersionId;
	
	private String status;
	private Long transformTaskId;
	private Long analysisLoadSourceId;
	private Integer attemptCount;
	private LocalDateTime nextAttemptAt;
	private String errorMessage;
	
	private LocalDateTime createdAt;
	private LocalDateTime updatedAt;
}

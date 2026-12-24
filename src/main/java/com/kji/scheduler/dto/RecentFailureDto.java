package com.kji.scheduler.dto;

import java.time.LocalDateTime;

import lombok.Data;

/**
 * 수집, 가공, 적재, 자동 등록 중 실패로 끝난 처리 한 건을 담는다.
 */
@Data
public class RecentFailureDto {
	
	// COLLECT, TRANSFORM, LOAD, AUTO_TRANSFORM, AUTO_LOAD
	private String stage;
	
	// 실패로 끝난 시각(서버 시간대). 자동 등록은 마지막 갱신 시각
	private LocalDateTime failedAt;
	
	// 수집 실패일 때 External API 이름
	private String targetName;
	private String errorMessage;
}

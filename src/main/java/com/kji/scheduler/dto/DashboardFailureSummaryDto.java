package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 조회 기간에 실패한 처리 건수를 단계별로 묶고 가장 최근 실패의 오류 메시지를 담는다.
 */
@Data
public class DashboardFailureSummaryDto {
	
	// COLLECT, TRANSFORM, LOAD, AUTO_TRANSFORM, AUTO_LOAD
	private String stage;
	private long failedCount;
	private String latestErrorMessage;
	
	// 수집 실패일 때 가장 최근 실패한 External API 이름
	private String latestTargetName;
}

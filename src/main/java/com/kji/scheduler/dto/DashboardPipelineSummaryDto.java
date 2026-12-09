package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 데이터 처리 단계(수집, 가공, 적재)별 현재 대기 건수와 조회 기간의 처리 실적을 담는다.
 */
@Data
public class DashboardPipelineSummaryDto {
	
	private long apiExecutionCount;
	private long apiSuccessCount;
	private long apiFailedCount;
	private long collectedCount;
	
	private long pendingTransformCount;
	private long transformCreatedCount;
	private long transformSuccessCount;
	private long transformFailedCount;
	
	private long pendingLoadCount;
	private long loadCreatedCount;
	private long loadSuccessCount;
	private long loadFailedCount;
	private long autoLoadRegistrationFailedCount;
}

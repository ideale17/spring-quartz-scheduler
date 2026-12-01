package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 데이터 처리 단계별 현재 대기 건수와 최근 처리 실적을 담는다.
 */
@Data
public class DashboardPipelineSummaryDto {

	private long todayRawDataCount;
	private long recentRawDataCount;
	private long recentApiSuccessCount;
	private long recentApiFailedCount;

	private long pendingTransformCount;
	private long recentTransformCreatedCount;
	private long recentTransformSuccessCount;
	private long recentTransformFailedCount;

	private long pendingAutoLoadCount;
	private long recentAutoLoadEligibleCount;
	private long recentAutoLoadRegisteredCount;
	private long recentAutoLoadFailedCount;

	private long pendingLoadCount;
	private long recentLoadCreatedCount;
	private long recentLoadSuccessCount;
	private long recentLoadFailedCount;
}

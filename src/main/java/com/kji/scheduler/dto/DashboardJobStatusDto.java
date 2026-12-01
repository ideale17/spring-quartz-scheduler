package com.kji.scheduler.dto;

import java.time.LocalDateTime;

import lombok.Data;

/**
 * 데이터 처리 Job의 스케줄 상태와 최근 실행 정보를 담는다.
 */
@Data
public class DashboardJobStatusDto {

	private String jobName;
	private String jobGroup;
	private String jobClassName;
	private String schedulerTriggerState;
	private LocalDateTime lastFireTime;
	private String lastExecutionStatus;
	private LocalDateTime nextFireTime;
}

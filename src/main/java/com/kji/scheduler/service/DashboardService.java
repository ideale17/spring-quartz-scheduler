package com.kji.scheduler.service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.TriggerKey;
import org.springframework.stereotype.Service;

import com.kji.scheduler.dto.DashboardDto;
import com.kji.scheduler.dto.DashboardExecutionSummaryDto;
import com.kji.scheduler.dto.DashboardJobStatusDto;
import com.kji.scheduler.dto.JobInfoDto;
import com.kji.scheduler.dto.RecentFailedJobDto;
import com.kji.scheduler.mapper.DashboardMapper;
import com.kji.scheduler.mapper.DynamicJobMapper;
import com.kji.scheduler.repository.JobClassRegistry;

@Service
public class DashboardService {
	
	private final Scheduler scheduler;
	private final DynamicJobMapper dynamicJobMapper;
	private final DashboardMapper dashboardMapper;
	private final JobClassRegistry jobClassRegistry;
	
	public DashboardService(Scheduler scheduler, DynamicJobMapper dynamicJobMapper, DashboardMapper dashboardMapper,
			JobClassRegistry jobClassRegistry) {
		this.scheduler = scheduler;
		this.dynamicJobMapper = dynamicJobMapper;
		this.dashboardMapper = dashboardMapper;
		this.jobClassRegistry = jobClassRegistry;
	}
	
	/**
	 * 전체 API의 데이터 처리 현황과 Scheduler 실행 현황을 조회한다.
	 *
	 * @return 대시보드 현황 정보
	 * @throws SchedulerException Job 트리거 상태 조회 중 Quartz 오류가 발생한 경우
	 */
	public DashboardDto getDashboard() throws SchedulerException {
		return getDashboard(null);
	}
	
	/**
	 * 선택한 API의 데이터 처리 현황과 시스템 전체 Scheduler 실행 현황을 조회한다.
	 *
	 * @param externalApiId 데이터 처리 현황을 제한할 External API 식별자
	 * @return 대시보드 현황 정보
	 * @throws SchedulerException Job 트리거 상태 조회 중 Quartz 오류가 발생한 경우
	 */
	public DashboardDto getDashboard(Long externalApiId) throws SchedulerException {
		
		if (externalApiId != null && externalApiId <= 0) {
			throw new IllegalArgumentException("External API 식별자는 1 이상이어야 합니다.");
		}
		
		// 1. 데이터 처리 집계에 사용할 기준 시각과 Job 목록을 조회한다.
		LocalDateTime queriedAt = LocalDateTime.now();
		LocalDateTime todayStart = queriedAt.toLocalDate().atStartOfDay();
		List<JobInfoDto> jobList = dynamicJobMapper.findAllJobList();
		
		// 2. 전체 Job 수와 Quartz 상태별 건수를 계산하고 Registry에 등록된 클래스의 Job을 식별한다.
		int totalJobCount = jobList.size();
		int normalJobCount = 0;
		int pausedJobCount = 0;
		Set<String> availableJobTypes = jobClassRegistry.getAvailableJobTypes();
		List<JobInfoDto> pipelineJobList = new ArrayList<>();
		
		for (JobInfoDto jobInfo : jobList) {
			
			Trigger.TriggerState triggerState = getSchedulerTriggerState(jobInfo);
			
			if (triggerState == Trigger.TriggerState.NORMAL) {
				normalJobCount++;
			} else if (triggerState == Trigger.TriggerState.PAUSED) {
				pausedJobCount++;
			}
			
			String jobClassName = jobInfo.getJobClassName();
			
			if (jobClassName != null && availableJobTypes.contains(jobClassName)) {
				jobInfo.setSchedulerTriggerState(triggerState.name());
				pipelineJobList.add(jobInfo);
			}
		}
		
		// 3. 오늘 실행 현황과 최근 실패 Job을 조회한다.
		DashboardExecutionSummaryDto executionSummary = dashboardMapper.findTodayExecutionSummary(todayStart, todayStart.plusDays(1));
		List<RecentFailedJobDto> recentFailedJobs = dashboardMapper.findRecentFailedJobs();
		
		// 4. Scheduler 실행 현황과 단계별 처리 현황을 응답에 설정한다.
		DashboardDto dashboard = new DashboardDto();
		
		dashboard.setTotalJobCount(totalJobCount);
		dashboard.setNormalJobCount(normalJobCount);
		dashboard.setPausedJobCount(pausedJobCount);
		
		dashboard.setTodayExecutionCount(executionSummary.getTotalCount());
		dashboard.setTodaySuccessCount(executionSummary.getSuccessCount());
		dashboard.setTodayFailedCount(executionSummary.getFailedCount());
		
		dashboard.setRecentFailedJobs(recentFailedJobs);
		dashboard.setQueriedAt(queriedAt);
		dashboard.setPipelineSummary(dashboardMapper.findPipelineSummary(externalApiId, todayStart, queriedAt.minusHours(1), queriedAt));
		dashboard.setPipelineJobs(getPipelineJobStatuses(pipelineJobList));
		
		return dashboard;
	}
	
	private List<DashboardJobStatusDto> getPipelineJobStatuses(List<JobInfoDto> jobs) throws SchedulerException {
		
		if (jobs.isEmpty()) {
			return List.of();
		}
		
		Map<JobKey, DashboardJobStatusDto> latestExecutions = dashboardMapper.findLatestJobExecutions(jobs).stream()
				.collect(Collectors.toMap(
						execution -> JobKey.jobKey(execution.getJobName(), execution.getJobGroup()), Function.identity()));
		
		List<DashboardJobStatusDto> statuses = new ArrayList<>();
		
		for (JobInfoDto job : jobs) {
			JobKey jobKey = JobKey.jobKey(job.getJobName(), job.getJobGroup());
			DashboardJobStatusDto status = latestExecutions.getOrDefault(jobKey, new DashboardJobStatusDto());
			status.setJobName(job.getJobName());
			status.setJobGroup(job.getJobGroup());
			status.setJobClassName(job.getJobClassName());
			status.setSchedulerTriggerState(job.getSchedulerTriggerState());
			status.setNextFireTime(getNextFireTime(job));
			statuses.add(status);
		}
		
		return statuses;
	}
	
	private LocalDateTime getNextFireTime(JobInfoDto job) throws SchedulerException {
		
		if (!"NORMAL".equals(job.getSchedulerTriggerState()) && !"BLOCKED".equals(job.getSchedulerTriggerState())) {
			return null;
		}
		
		Trigger trigger = scheduler.getTrigger(TriggerKey.triggerKey(job.getTriggerName(), job.getTriggerGroup()));
		Date nextFireTime = trigger == null ? null : trigger.getNextFireTime();
		return nextFireTime == null ? null : LocalDateTime.ofInstant(nextFireTime.toInstant(), ZoneId.systemDefault());
		
	}
	
	/**
	 * Quartz Scheduler 기준으로 Job의 트리거 상태를 조회한다.
	 *
	 * @param jobInfo 트리거 상태를 조회할 Job 정보
	 * @return 트리거 상태, 트리거가 없으면 NONE
	 * @throws SchedulerException 트리거 상태 조회 중 Quartz 오류가 발생한 경우
	 */
	private Trigger.TriggerState getSchedulerTriggerState(JobInfoDto jobInfo) throws SchedulerException {
		
		// 1. Trigger가 없는 Job은 NONE 상태로 처리한다.
		if (jobInfo.getTriggerName() == null || jobInfo.getTriggerGroup() == null) {
			return Trigger.TriggerState.NONE;
		}
		
		// 2. TriggerKey로 Quartz Scheduler의 논리적인 Trigger 상태를 조회한다.
		TriggerKey triggerKey = TriggerKey.triggerKey(jobInfo.getTriggerName(), jobInfo.getTriggerGroup());
		
		return scheduler.getTriggerState(triggerKey);
	}
	
}

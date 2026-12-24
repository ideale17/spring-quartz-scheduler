package com.kji.scheduler.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.kji.scheduler.dto.DashboardExecutionSummaryDto;
import com.kji.scheduler.dto.DashboardFailureSummaryDto;
import com.kji.scheduler.dto.DashboardJobStatusDto;
import com.kji.scheduler.dto.DashboardPipelineSummaryDto;
import com.kji.scheduler.dto.JobInfoDto;
import com.kji.scheduler.dto.RecentFailureDto;
import com.kji.scheduler.dto.RecentFailedJobDto;

@Mapper
public interface DashboardMapper {
	
	/**
	 * 지정한 실행 시간 범위의 전체 실행 건수와 성공·실패 건수를 조회한다.
	 *
	 * @param startDateTime 조회 시작 시각(포함)
	 * @param endDateTime 조회 종료 시각(미포함)
	 * @return 전체 실행 건수와 성공·실패 건수
	 */
	DashboardExecutionSummaryDto findTodayExecutionSummary(
			@Param("startDateTime") LocalDateTime startDateTime,
			@Param("endDateTime") LocalDateTime endDateTime);
	
	/**
	 * 최근 실패한 Job 실행 이력을 실행 시각과 이력 식별자 내림차순으로 최대 5건 조회한다.
	 *
	 * @return 최근 실패한 Job 실행 이력 목록
	 */
	List<RecentFailedJobDto> findRecentFailedJobs();
	
	/**
	 * 수집, 가공, 적재 단계별 현재 대기 건수와 지정한 기간의 처리 실적을 조회한다.
	 *
	 * @param externalApiId 집계를 제한할 External API 식별자(null: 전체 API)
	 * @param startDateTime 조회 시작 시각(포함)
	 * @param endDateTime 조회 종료 시각(미포함)
	 * @return 단계별 대기 건수와 처리 실적
	 */
	DashboardPipelineSummaryDto findPipelineSummary(
			@Param("externalApiId") Long externalApiId,
			@Param("startDateTime") LocalDateTime startDateTime,
			@Param("endDateTime") LocalDateTime endDateTime);
	
	/**
	 * 지정한 시간 범위에 실패로 끝난 수집, 가공, 적재, 자동 등록 건수를 단계별로 조회한다.
	 * 실패가 없는 단계는 결과에 포함하지 않는다.
	 *
	 * @param startDateTime 조회 시작 시각(포함)
	 * @param endDateTime 조회 종료 시각(미포함)
	 * @return 단계별 실패 건수와 가장 최근 실패의 오류 메시지
	 */
	List<DashboardFailureSummaryDto> findFailureSummary(
			@Param("startDateTime") LocalDateTime startDateTime,
			@Param("endDateTime") LocalDateTime endDateTime);
	
	/**
	 * 수집, 가공, 적재, 자동 등록에서 실패로 끝난 처리를 최근 순으로 조회한다.
	 *
	 * @param limit 조회할 최대 건수
	 * @return 최근 실패 목록
	 */
	List<RecentFailureDto> findRecentFailures(@Param("limit") int limit);
	
	List<DashboardJobStatusDto> findLatestJobExecutions(@Param("jobs") List<JobInfoDto> jobs);
	
}

package com.kji.scheduler.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.kji.scheduler.dto.ExternalApiCallHistorySearchDto;
import com.kji.scheduler.dto.ExternalApiCallHistorySummaryDto;
import com.kji.scheduler.dto.ExternalApiExecutionLogDto;
import com.kji.scheduler.dto.ExternalApiExecutionStatusDto;

@Mapper
public interface ExternalApiExecutionLogMapper {
	
	/**
	 * External API 실행 시작 정보를 저장한다.
	 *
	 * @param externalApiExecutionLogDto 저장할 External API 실행 이력 정보
	 */
	void insertStart(ExternalApiExecutionLogDto externalApiExecutionLogDto);
	
	/**
	 * 실행 식별자를 조건으로 종료 시간, 소요 시간, 실행 상태와 오류 메시지를 수정한다.
	 *
	 * @param externalApiExecutionLogDto 실행 식별자를 포함한 실행 종료 정보
	 */
	void updateFinish(ExternalApiExecutionLogDto externalApiExecutionLogDto);
	
	/**
	 * 서버 종료로 RUNNING에 멈춘 External API 실행을 실패 상태로 변경한다.
	 *
	 * @param errorMessage 중단 사유
	 * @return 변경된 행 수
	 */
	int markInterruptedExecutionsFailed(@Param("errorMessage") String errorMessage);
	
	/**
	 * 검색 조건과 페이징 정보로 External API 실행 이력과 호출 집계 정보를 조회한다.
	 *
	 * @param searchDto External API 실행 이력 검색 조건과 페이징 정보
	 * @return 호출 집계 정보를 포함한 실행 이력 목록
	 */
	List<ExternalApiCallHistorySummaryDto> findExecutionHistory(ExternalApiCallHistorySearchDto searchDto);

	/**
	 * 검색 조건에 맞는 External API 실행 이력의 전체 건수를 조회한다.
	 *
	 * @param searchDto External API 실행 이력 검색 조건
	 * @return 검색 조건에 맞는 전체 실행 이력 건수
	 */
	long countExecutionHistory(ExternalApiCallHistorySearchDto searchDto);
	
	/**
	 * 실행 식별자로 External API 실행 이력을 조회한다.
	 *
	 * @param executionId 실행 식별자
	 * @return External API 실행 이력
	 */
	ExternalApiExecutionLogDto findExecutionById(@Param("executionId") String executionId);
	
	/**
	 * 실행 식별자 목록으로 실행 상태와 요청 진행 정보를 조회한다.
	 *
	 * @param executionIds 한 건 이상의 실행 식별자
	 * @return 실행별 진행 상태 목록
	 */
	List<ExternalApiExecutionStatusDto> findExecutionStatuses(@Param("executionIds") List<String> executionIds);
	
	/**
	 * 지정한 실행을 원본으로 재처리한 실행 건수를 조회한다.
	 *
	 * @param sourceExecutionId 재처리 원본 실행 식별자
	 * @return 재처리 실행 건수
	 */
	int countReprocessExecutions(@Param("sourceExecutionId") String sourceExecutionId);
	
}

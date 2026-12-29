package com.kji.scheduler.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.kji.scheduler.dto.ExternalApiCallHistoryPageDto;
import com.kji.scheduler.dto.ExternalApiCallHistorySearchDto;
import com.kji.scheduler.dto.ExternalApiCallHistorySummaryDto;
import com.kji.scheduler.dto.ExternalApiExecutionLogDto;
import com.kji.scheduler.dto.ExternalApiExecutionStatusDto;
import com.kji.scheduler.mapper.ExternalApiExecutionLogMapper;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ExternalApiExecutionLogService {
	
	static final String ALREADY_REPROCESSED_MESSAGE = "이미 재처리한 실행입니다. 가장 최근 재처리 실행에서 다시 시도하세요.";
	
	// 같은 API의 RUNNING 이력을 하나로 제한하는 UNIQUE 인덱스
	private static final String RUNNING_INDEX_NAME = "uq_external_api_exec_running";
	
	private static final int MAX_STATUS_COUNT = 100;
	
	private final ExternalApiExecutionLogMapper mapper;
	
	/**
	 * External API 실행 시작 이력을 저장한다.
	 *
	 * @param executionLogDto External API 실행 이력 정보
	 * @throws IllegalStateException 같은 API가 이미 실행 중이거나, 다른 요청이 같은 실행을 먼저 재처리한 경우
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void insertStart(ExternalApiExecutionLogDto executionLogDto) {
		
		// 1. 실행 시작 시간과 상태를 설정한다.
		executionLogDto.setStartedAt(LocalDateTime.now());
		executionLogDto.setStatus("RUNNING");
		
		// 2. External API 실행 시작 이력을 저장한다.
		try {
			mapper.insertStart(executionLogDto);
			
		} catch (DuplicateKeyException e) {
			
			// 3. 같은 API가 실행 중이면 새로 실행하지 않는다. Job 이력에는 가장 안쪽 원인의 메시지가 저장되므로 DB 예외를 연결하지 않는다.
			String message = e.getMessage();
			
			if (message != null && message.toLowerCase(Locale.ROOT).contains(RUNNING_INDEX_NAME)) {
				throw new ExternalApiProcessException("이미 실행 중인 API입니다. 실행이 끝난 뒤 다시 시도하세요.");
			}
			
			// 4. 재처리 원본의 UNIQUE 인덱스 위반이면 이미 재처리한 실행으로 안내한다.
			if (executionLogDto.getSourceExecutionId() != null) {
				throw new IllegalStateException(ALREADY_REPROCESSED_MESSAGE, e);
			}
			
			throw e;
		}
	}
	
	/**
	 * External API 실행을 성공 상태로 종료하고 이력을 갱신한다.
	 *
	 * @param executionLogDto External API 실행 이력 정보
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void markSuccess(ExternalApiExecutionLogDto executionLogDto) {
		
		// 1. 실행 종료 정보를 설정한다.
		setFinishInfo(executionLogDto);
		executionLogDto.setStatus("SUCCESS");
		executionLogDto.setErrorMessage(null);
		
		// 2. External API 실행 결과를 갱신한다.
		mapper.updateFinish(executionLogDto);
	}
	
	/**
	 * External API 실행을 실패 상태로 종료하고 오류 메시지와 이력을 갱신한다.
	 *
	 * @param executionLogDto External API 실행 이력 정보
	 * @param errorMessage 저장할 오류 메시지
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void markFailed(ExternalApiExecutionLogDto executionLogDto, String errorMessage) {
		
		// 1. 오류 메시지가 저장 가능한 길이를 초과하면 자른다.
		if (errorMessage != null && errorMessage.length() > 2000) {
			errorMessage = errorMessage.substring(0, 2000);
		}
		
		// 2. 실행 종료 정보를 설정한다.
		setFinishInfo(executionLogDto);
		executionLogDto.setStatus("FAILED");
		executionLogDto.setErrorMessage(errorMessage);
		
		// 3. External API 실행 결과를 갱신한다.
		mapper.updateFinish(executionLogDto);
	}
	
	/**
	 * External API 실행 종료 시간과 전체 소요 시간을 설정한다.
	 *
	 * @param executionLogDto 종료 정보를 설정할 External API 실행 이력 정보
	 */
	private void setFinishInfo(ExternalApiExecutionLogDto executionLogDto) {
		
		// 1. 실행 종료 시간을 설정한다.
		LocalDateTime finishedAt = LocalDateTime.now();
		executionLogDto.setFinishedAt(finishedAt);
		
		// 2. 실행 시작 시간이 있으면 전체 소요 시간을 계산한다.
		if (executionLogDto.getStartedAt() != null) {
			long runMillis = Duration.between(executionLogDto.getStartedAt(), finishedAt).toMillis();
			executionLogDto.setRunMillis(runMillis);
		}
	}
	
	/**
	 * 검색 조건에 맞는 External API 실행 이력을 조회한다.
	 *
	 * @param searchDto External API 실행 이력 검색 조건
	 * @return 페이지 정보를 포함한 External API 실행 이력
	 */
	public ExternalApiCallHistoryPageDto getExecutionHistory(ExternalApiCallHistorySearchDto searchDto) {
		
		// 1. 종료일이 있으면 조회 종료 시각을 다음 날로 계산한다.
		if (searchDto.getEndDate() != null) {
			searchDto.setEndDateExclusive(searchDto.getEndDate().plusDays(1));
		}
		
		// 2. 검색조건으로 External API 실행 이력을 조회한다.
		List<ExternalApiCallHistorySummaryDto> content = mapper.findExecutionHistory(searchDto);
		
		// 3. 동일한 검색조건의 전체 실행 이력 건수를 조회한다.
		long totalCount = mapper.countExecutionHistory(searchDto);
		
		// 4. 조회 결과와 페이징 정보를 반환한다.
		return new ExternalApiCallHistoryPageDto(
				content,
				totalCount,
				searchDto.getPage(),
				searchDto.getSize()
		);
		
	}
	
	/**
	 * 실행 식별자 목록으로 External API 실행의 진행 상태를 조회한다.
	 *
	 * @param executionIds 실행 식별자 목록
	 * @return 존재하는 실행의 진행 상태 목록
	 * @throws IllegalArgumentException 실행 식별자가 너무 많은 경우
	 */
	public List<ExternalApiExecutionStatusDto> getExecutionStatuses(List<String> executionIds) {
		
		// 1. 조회할 실행이 없으면 빈 목록을 반환한다.
		if (executionIds == null || executionIds.isEmpty()) {
			return List.of();
		}
		
		// 2. 한 번에 조회할 수 있는 실행 수를 확인한다.
		if (executionIds.size() > MAX_STATUS_COUNT) {
			throw new IllegalArgumentException("진행 상태는 한 번에 " + MAX_STATUS_COUNT + "건까지 조회할 수 있습니다.");
		}
		
		// 3. 실행별 진행 상태를 조회한다.
		return mapper.findExecutionStatuses(executionIds);
	}
	
	/**
	 * RESTART 대상 실행 이력을 조회하고 재처리 가능 여부를 검증한다.
	 *
	 * @param executionId 재처리할 실행 식별자
	 * @return 재처리 대상 실행 이력
	 * @throws IllegalArgumentException 실행 식별자가 올바르지 않은 경우
	 * @throws IllegalStateException 재처리할 수 없는 실행인 경우
	 */
	public ExternalApiExecutionLogDto getRestartTarget(String executionId) {
		
		// 1. 실행 식별자를 검증한다.
		if (executionId == null || executionId.isBlank()) {
			throw new IllegalArgumentException("재처리할 External API 실행 식별자가 없습니다.");
		}
		
		// 2. 재처리 대상 실행 이력을 조회한다.
		ExternalApiExecutionLogDto executionLog = mapper.findExecutionById(executionId);
		
		if (executionLog == null) {
			throw new IllegalArgumentException("존재하지 않는 External API 실행 이력입니다. executionId: " + executionId);
		}
		
		// 3. 실패한 실행만 재처리할 수 있도록 검증한다.
		if (!"FAILED".equals(executionLog.getStatus())) {
			throw new IllegalStateException("실패한 External API 실행만 재처리할 수 있습니다.");
		}
		
		return executionLog;
	}
	
	/**
	 * 지정한 실행을 이미 다른 실행으로 재처리했는지 확인한다.
	 *
	 * @param executionId 확인할 실행 식별자
	 * @return 재처리한 실행이 있으면 true
	 */
	public boolean isReprocessed(String executionId) {
		return mapper.countReprocessExecutions(executionId) > 0;
	}
	
}

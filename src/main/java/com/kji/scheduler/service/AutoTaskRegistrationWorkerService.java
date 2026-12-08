package com.kji.scheduler.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;

import com.kji.scheduler.dto.AutoTaskRegistrationDto;
import com.kji.scheduler.mapper.AutoTaskRegistrationMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * 자동 가공·적재 등록 요청별로 실제 작업의 등록을 시도하고 실패한 요청의 재시도를 관리한다.
 */
@Slf4j
@Service
public class AutoTaskRegistrationWorkerService {
	private static final int MAX_ATTEMPTS = 3;
	private static final long RETRY_DELAY_MINUTES = 1;
	
	private final AutoTaskRegistrationMapper autoTaskRegistrationMapper;
	private final AutoTransformTaskRegistrationService autoTransformTaskRegistrationService;
	private final AutoAnalysisLoadRegistrationService autoAnalysisLoadRegistrationService;
	
	public AutoTaskRegistrationWorkerService(AutoTaskRegistrationMapper autoTaskRegistrationMapper,
			AutoTransformTaskRegistrationService autoTransformTaskRegistrationService,
			AutoAnalysisLoadRegistrationService autoAnalysisLoadRegistrationService) {
		this.autoTaskRegistrationMapper = autoTaskRegistrationMapper;
		this.autoTransformTaskRegistrationService = autoTransformTaskRegistrationService;
		this.autoAnalysisLoadRegistrationService = autoAnalysisLoadRegistrationService;
	}
	
	/**
	 * 수집 직후 등록되지 않은 자동 가공 요청을 처리한다.
	 *
	 * @param batchSize 한 번에 조회할 최대 요청 건수
	 * @return 새로 등록한 가공 작업 건수
	 */
	public int registerPendingTransformTasks(int batchSize) {
		// 1. 최초 등록 또는 재시도를 할 수 있는 가공 요청을 조회한다.
		List<Long> registrationIds = autoTaskRegistrationMapper.findPendingAutoTaskRegistrationIds("TRANSFORM", LocalDateTime.now(), batchSize);
		
		// 2. 수집 직후 등록과 같은 처리 흐름으로 요청을 처리한다.
		return registerTransformTasks(registrationIds);
	}
	
	/**
	 * 가공 성공 후 저장된 자동 적재 요청 중 등록할 차례가 된 요청을 처리한다.
	 *
	 * @param batchSize 한 번에 조회할 최대 요청 건수
	 * @return 새로 등록한 적재 작업 건수
	 */
	public int registerPendingLoadTasks(int batchSize) {
		// 1. 최초 등록 또는 재시도를 할 수 있는 적재 요청을 조회한다.
		List<Long> registrationIds = autoTaskRegistrationMapper.findPendingAutoTaskRegistrationIds("LOAD", LocalDateTime.now(), batchSize);
		
		// 2. 조회한 요청별로 적재 작업 등록을 시도한다.
		return registerLoadTasks(registrationIds);
	}
	
	/**
	 * 수집 시 저장한 자동 가공 등록 요청에 대해 가공 작업 생성을 시도한다.
	 *
	 * @param registrationIds 처리할 자동 가공 등록 요청 식별자 목록
	 * @return 새로 등록한 가공 작업 건수
	 */
	public int registerTransformTasks(List<Long> registrationIds) {
		
		int registeredCount = 0;
		
		// 1. 가공 등록 요청마다 별도 트랜잭션에서 작업을 등록한다.
		for (Long registrationId : registrationIds) {
			
			AutoTaskRegistrationDto attempt = new AutoTaskRegistrationDto();
			attempt.setRegistrationId(registrationId);
			
			try {
				registeredCount += autoTransformTaskRegistrationService.registerAutoTransformTask(attempt);
			} catch (Exception e) {
				log.error("자동 가공 작업 등록 실패. registrationId: {}", registrationId, e);
				
				// 2. 요청을 선점하기 전에 실패한 경우에는 시도 횟수를 변경하지 않는다.
				if (attempt.getAttemptCount() == null) {
					continue;
				}
				
				prepareRegistrationFailure(attempt, "자동 가공 작업 등록에 실패했습니다.");
				
				try {
					autoTransformTaskRegistrationService.recordRegistrationFailure(attempt);
				} catch (Exception statusException) {
					log.error("자동 가공 등록 실패 정보 저장 실패. registrationId: {}", registrationId, statusException);
				}
			}
		}
		
		return registeredCount;
	}
	
	/**
	 * 자동 적재 요청을 건별로 등록하고, 실패하더라도 나머지 요청은 계속 처리한다.
	 *
	 * @param registrationIds 처리할 자동 적재 등록 요청 식별자 목록
	 * @return 새로 등록한 적재 작업 건수
	 */
	private int registerLoadTasks(List<Long> registrationIds) {
		
		int registeredCount = 0;
		
		// 1. 적재 등록 요청마다 별도 트랜잭션에서 작업을 등록한다.
		for (Long registrationId : registrationIds) {
			AutoTaskRegistrationDto attempt = new AutoTaskRegistrationDto();
			attempt.setRegistrationId(registrationId);
			
			try {
				registeredCount += autoAnalysisLoadRegistrationService.registerAutoLoadTask(attempt);
			} catch (Exception e) {
				log.error("자동 적재 작업 등록 실패. registrationId: {}", registrationId, e);
				
				// 2. 요청을 선점하기 전에 실패한 경우에는 시도 횟수를 변경하지 않는다.
				if (attempt.getAttemptCount() == null) {
					continue;
				}
				
				prepareRegistrationFailure(attempt, "자동 적재 작업 등록에 실패했습니다.");
				
				try {
					autoAnalysisLoadRegistrationService.recordRegistrationFailure(attempt);
				} catch (Exception statusException) {
					log.error("자동 적재 등록 실패 정보 저장 실패. registrationId: {}", registrationId, statusException);
				}
			}
		}
		
		return registeredCount;
	}
	
	/**
	 * 실패 사유를 설정하고 재시도할 수 있는 요청에는 다음 시도 시각을 지정한다.
	 *
	 * @param attempt 선점 시점의 시도 횟수를 담은 등록 요청
	 * @param errorMessage 등록 이력에 저장할 실패 사유
	 */
	private void prepareRegistrationFailure(AutoTaskRegistrationDto attempt, String errorMessage) {
		
		attempt.setErrorMessage(errorMessage);
		
		// 재시도 횟수가 남아 있으면 다음 시각을 정한다. 시각이 비어 있으면 최종 실패로 기록한다.
		if (attempt.getAttemptCount() + 1 < MAX_ATTEMPTS) {
			attempt.setNextAttemptAt(LocalDateTime.now().plusMinutes(RETRY_DELAY_MINUTES));
		}
	}
}

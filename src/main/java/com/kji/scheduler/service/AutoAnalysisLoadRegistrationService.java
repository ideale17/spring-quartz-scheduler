package com.kji.scheduler.service;

import java.util.List;

import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class AutoAnalysisLoadRegistrationService {
	
	private final AnalysisLoadStateService stateService;
	
	public AutoAnalysisLoadRegistrationService(AnalysisLoadStateService stateService) {
		this.stateService = stateService;
	}
	
	/**
	 * 가공에 성공한 작업의 자동 적재 등록 대기를 처리한다.
	 * 등록 또는 실패 기록은 작업마다 독립된 트랜잭션에서 수행한다.
	 *
	 * @param batchSize 한 번에 확인할 최대 작업 건수
	 */
	public void registerPendingLoads(int batchSize) {
		
		// 1. 자동 적재 등록 대기 작업을 조회한다.
		List<Long> transformTaskIds = stateService.findPendingAutoLoadTaskIds(batchSize);
		
		// 2. 작업별로 독립된 트랜잭션에서 적재 작업을 등록한다.
		for (Long transformTaskId : transformTaskIds) {
			
			try {
				stateService.registerPendingAutoLoad(transformTaskId);
				
			} catch (Exception e) {
				log.error("자동 적재 작업 등록 실패. transformTaskId: {}", transformTaskId, e);
				
				// 3. 등록 트랜잭션이 롤백된 뒤 별도 트랜잭션에서 실패를 기록한다.
				try {
					stateService.markAutoLoadRegistrationFailed(transformTaskId);
					
				} catch (Exception statusException) {
					log.error("자동 적재 등록 실패 상태 저장 실패. transformTaskId: {}", transformTaskId, statusException);
				}
			}
			
		}
		
	}
	
}


package com.kji.scheduler.service;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.kji.scheduler.dto.CollectRawDataDto;

@Service
public class CollectRawDataService {
	
	private static final Logger log = LoggerFactory.getLogger(CollectRawDataService.class);
	
	private final RawDataStorageService rawDataStorageService;
	private final AutoTaskRegistrationWorkerService autoTaskRegistrationWorkerService;
	
	public CollectRawDataService(
			RawDataStorageService rawDataStorageService,
			AutoTaskRegistrationWorkerService autoTaskRegistrationWorkerService) {
		this.rawDataStorageService = rawDataStorageService;
		this.autoTaskRegistrationWorkerService = autoTaskRegistrationWorkerService;
	}
	
	/**
	 * 수집 원본과 등록 요청을 저장한 후 요청별로 자동 가공 작업 등록을 시도한다.
	 *
	 * @param collectRawData 수집 원본 데이터
	 */
	public void insertCollectRawData(CollectRawDataDto collectRawData) {
		
		// 1. 수집 원본과 자동 가공 등록 요청을 같은 트랜잭션에서 저장한다.
		List<Long> registrationIds = rawDataStorageService.saveRawDataAndAutoTransformRegistrations(collectRawData);
		
		// 2. 저장이 확정된 요청마다 실제 가공 작업을 별도 트랜잭션에서 등록한다.
		int registeredCount = autoTaskRegistrationWorkerService.registerTransformTasks(registrationIds);
		
		log.info("자동 가공 작업 등록 결과. rawDataId: {}, externalApiId: {}, registeredCount: {}",
				collectRawData.getRawDataId(), collectRawData.getExternalApiId(), registeredCount);
	}
	
}

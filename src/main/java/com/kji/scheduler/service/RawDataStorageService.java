
package com.kji.scheduler.service;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.kji.scheduler.dto.AutoTaskRegistrationDto;
import com.kji.scheduler.dto.CollectRawDataDto;
import com.kji.scheduler.dto.TransformAutoConfigDto;
import com.kji.scheduler.mapper.AutoTaskRegistrationMapper;
import com.kji.scheduler.mapper.CollectRawDataMapper;
import com.kji.scheduler.mapper.TransformAutoConfigMapper;

@Service
public class RawDataStorageService {
	
	private final CollectRawDataMapper collectRawDataMapper;
	private final TransformAutoConfigMapper transformAutoConfigMapper;
	private final AutoTaskRegistrationMapper autoTaskRegistrationMapper;
	
	public RawDataStorageService(CollectRawDataMapper collectRawDataMapper,
			TransformAutoConfigMapper transformAutoConfigMapper,
			AutoTaskRegistrationMapper autoTaskRegistrationMapper) {
		this.collectRawDataMapper = collectRawDataMapper;
		this.transformAutoConfigMapper = transformAutoConfigMapper;
		this.autoTaskRegistrationMapper = autoTaskRegistrationMapper;
	}
	
	/**
	 * 수집 원본과 규칙 버전별 자동 가공 등록 요청을 같은 트랜잭션에서 저장한다.
	 *
	 * @param collectRawData 수집 원본 데이터
	 * @return 생성된 자동 가공 등록 요청 식별자 목록
	 * @throws IllegalArgumentException 수집 정보가 올바르지 않은 경우
	 * @throws IllegalStateException 저장에 실패한 경우
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public List<Long> saveRawDataAndAutoTransformRegistrations(CollectRawDataDto collectRawData) {
		
		// 1. 수집 원본 데이터 정보를 검증한다.
		if (collectRawData == null || collectRawData.getExternalApiId() == null
				|| collectRawData.getExternalApiId() < 1) {
			throw new IllegalArgumentException("수집 데이터의 External API 식별자가 올바르지 않습니다.");
		}
		
		// 2. Raw Data를 저장한다.
		int insertCount = collectRawDataMapper.insertCollectRawData(collectRawData);
		Long rawDataId = collectRawData.getRawDataId();
		
		if (insertCount != 1 || rawDataId == null) {
			throw new IllegalStateException("Raw Data 저장에 실패했습니다.");
		}
		
		// 3. 활성 자동 가공 규칙의 현재 버전을 조회한다.
		List<TransformAutoConfigDto> configs = transformAutoConfigMapper.findEnabledAutoTransformRules(collectRawData.getExternalApiId());
		List<Long> registrationIds = new ArrayList<>();
		
		// 4. 규칙 버전별 등록 요청을 원본과 함께 확정한다.
		for (TransformAutoConfigDto config : configs) {
			AutoTaskRegistrationDto registration = new AutoTaskRegistrationDto();
			registration.setRegistrationType("TRANSFORM");
			registration.setRawDataId(rawDataId);
			registration.setTransformRuleVersionId(config.getTransformRuleVersionId());
			
			int registrationInsertCount = autoTaskRegistrationMapper.insertAutoTaskRegistration(registration);
			Long registrationId = registration.getRegistrationId();
			
			if (registrationInsertCount != 1 || registrationId == null) {
				throw new IllegalStateException("자동 가공 등록 요청 저장에 실패했습니다.");
			}
			
			registrationIds.add(registrationId);
		}
		
		return registrationIds;
	}
	
}


package com.kji.scheduler.service;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.kji.scheduler.dto.AutoTaskRegistrationDto;
import com.kji.scheduler.dto.TransformTaskDto;
import com.kji.scheduler.mapper.AutoTaskRegistrationMapper;
import com.kji.scheduler.mapper.TransformAutoConfigMapper;
import com.kji.scheduler.mapper.TransformTaskMapper;

@Service
public class AutoTransformTaskRegistrationService {
	
	private final TransformAutoConfigMapper transformAutoConfigMapper;
	private final TransformTaskMapper transformTaskMapper;
	private final AutoTaskRegistrationMapper autoTaskRegistrationMapper;
	
	public AutoTransformTaskRegistrationService(
			TransformAutoConfigMapper transformAutoConfigMapper,
			TransformTaskMapper transformTaskMapper,
			AutoTaskRegistrationMapper autoTaskRegistrationMapper) {
		this.transformAutoConfigMapper = transformAutoConfigMapper;
		this.transformTaskMapper = transformTaskMapper;
		this.autoTaskRegistrationMapper = autoTaskRegistrationMapper;
	}
	
	/**
	 * 대기 중인 등록 요청을 잠그고 가공 작업을 생성한다.
	 *
	 * @param attempt 처리할 요청 식별자와 선점한 시도 횟수를 담는 정보
	 * @return 생성된 가공 작업 건수
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public int registerAutoTransformTask(AutoTaskRegistrationDto attempt) {
		
		// 1. 처리할 수 있는 자동 가공 등록 요청을 잠근다.
		AutoTaskRegistrationDto registration = autoTaskRegistrationMapper.lockPendingAutoTaskRegistration(
				attempt.getRegistrationId(), LocalDateTime.now());
		
		if (registration == null) {
			return 0;
		}
		
		if (!"TRANSFORM".equals(registration.getRegistrationType())) {
			throw new IllegalArgumentException("자동 가공 등록 요청만 처리할 수 있습니다.");
		}

		attempt.setAttemptCount(registration.getAttemptCount());
		
		// 2. 요청에 확정된 가공 규칙 버전과 일치하는 현재 적재 모델 버전을 확인한다.
		Long analysisModelVersionId = transformAutoConfigMapper.findEnabledAutoLoadModelVersionId(
				registration.getRawDataId(), registration.getTransformRuleVersionId());
		
		// 3. 요청의 원본과 규칙 버전으로 대기 작업을 등록한다.
		TransformTaskDto task = new TransformTaskDto();
		task.setRawDataId(registration.getRawDataId());
		task.setTransformRuleVersionId(registration.getTransformRuleVersionId());
		task.setAnalysisModelVersionId(analysisModelVersionId);
		task.setRequestType("SCHEDULED");
		task.setStatus("PENDING");
		
		int insertCount = transformTaskMapper.insertTransformTask(task);
		Long transformTaskId = task.getTransformTaskId();
		
		if (insertCount != 1 || transformTaskId == null) {
			throw new IllegalStateException("자동 가공 작업 등록에 실패했습니다.");
		}
		
		// 4. 작업 생성과 같은 트랜잭션에서 등록 완료 상태를 저장한다.
		registration.setTransformTaskId(transformTaskId);
		int updateCount = autoTaskRegistrationMapper.updateAutoTaskRegistrationComplete(registration, false);
		
		if (updateCount != 1) {
			throw new IllegalStateException("자동 가공 등록 완료 상태를 저장하지 못했습니다.");
		}
		
		return insertCount;
	}
	
	/**
	 * 작업 생성이 롤백된 뒤 등록 실패 정보를 별도 트랜잭션에 기록한다.
	 *
	 * @param attempt 실패한 요청과 다음 재시도 정보를 담은 요청
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void recordRegistrationFailure(AutoTaskRegistrationDto attempt) {
		autoTaskRegistrationMapper.updateAutoTaskRegistrationFailure(attempt);
	}
	
}

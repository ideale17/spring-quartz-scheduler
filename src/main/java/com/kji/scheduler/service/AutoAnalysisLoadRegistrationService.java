package com.kji.scheduler.service;

import java.time.LocalDateTime;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.kji.scheduler.dto.AutoTaskRegistrationDto;
import com.kji.scheduler.mapper.AnalysisLoadMapper;
import com.kji.scheduler.mapper.AutoTaskRegistrationMapper;

@Service
public class AutoAnalysisLoadRegistrationService {

	private final AnalysisLoadMapper analysisLoadMapper;
	private final AutoTaskRegistrationMapper autoTaskRegistrationMapper;

	public AutoAnalysisLoadRegistrationService(AnalysisLoadMapper analysisLoadMapper,
			AutoTaskRegistrationMapper autoTaskRegistrationMapper) {
		this.analysisLoadMapper = analysisLoadMapper;
		this.autoTaskRegistrationMapper = autoTaskRegistrationMapper;
	}
	
	/**
	 * 대기 중인 등록 요청을 잠그고 적재 작업을 등록한다.
	 *
	 * @param attempt 요청 식별자와 선점한 요청 정보를 담는 DTO
	 * @return 새로 등록한 적재 작업 건수
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public int registerAutoLoadTask(AutoTaskRegistrationDto attempt) {
		// 1. 처리할 수 있는 자동 적재 등록 요청을 잠근다.
		AutoTaskRegistrationDto registration = autoTaskRegistrationMapper.lockPendingAutoTaskRegistration(
				attempt.getRegistrationId(), LocalDateTime.now());

		if (registration == null) { return 0; }

		if (!"LOAD".equals(registration.getRegistrationType())) {
			throw new IllegalArgumentException("자동 적재 등록 요청만 처리할 수 있습니다.");
		}

		Long transformResultId = registration.getTransformResultId();
		Long modelVersionId = registration.getAnalysisModelVersionId();
		attempt.setAttemptCount(registration.getAttemptCount());
		attempt.setTransformResultId(transformResultId);
		attempt.setAnalysisModelVersionId(modelVersionId);

		// 2. 적재 작업을 등록하거나 동일한 모델 버전과 원본의 기존 작업을 확인한다.
		int insertCount = analysisLoadMapper.insertAutoLoadSource(transformResultId, modelVersionId);
		Long loadSourceId = analysisLoadMapper.findAutoLoadSourceId(transformResultId, modelVersionId);

		if (loadSourceId == null) {
			throw new IllegalStateException("가공 결과와 확정된 적재 모델 버전을 확인해 주세요.");
		}

		// 3. 실제 적재 작업과 등록 요청을 연결하고 기존 조회에 쓰는 상태도 반영한다.
		boolean alreadyRegistered = insertCount == 0;
		registration.setAnalysisLoadSourceId(loadSourceId);
		int updateCount = autoTaskRegistrationMapper.updateAutoTaskRegistrationComplete(registration, alreadyRegistered);

		if (updateCount != 1) {
			throw new IllegalStateException("자동 적재 등록 완료 상태를 저장하지 못했습니다.");
		}

		analysisLoadMapper.updateAutoLoadRegistration(transformResultId, modelVersionId,
				alreadyRegistered ? "ALREADY_REGISTERED" : "REGISTERED", null);
		return insertCount;
	}

	/**
	 * 작업 생성이 롤백된 뒤 실패를 기록한다. 재시도가 끝나면 기존 조회에도 실패를 반영한다.
	 *
	 * @param attempt 실패한 요청과 다음 재시도 정보를 담은 요청
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void recordRegistrationFailure(AutoTaskRegistrationDto attempt) {
		int updateCount = autoTaskRegistrationMapper.updateAutoTaskRegistrationFailure(attempt);

		if (updateCount == 1 && attempt.getNextAttemptAt() == null) {
			analysisLoadMapper.updateAutoLoadRegistration(attempt.getTransformResultId(), attempt.getAnalysisModelVersionId(),
					"FAILED", attempt.getErrorMessage());
		}
	}
	
}

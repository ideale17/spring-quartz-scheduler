
package com.kji.scheduler.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kji.scheduler.dto.RawDataDetailDto;
import com.kji.scheduler.dto.TransformAutoConfigDto;
import com.kji.scheduler.dto.TransformRuleRequestDto;
import com.kji.scheduler.dto.TransformRuleVersionDto;
import com.kji.scheduler.dto.TransformTaskDto;
import com.kji.scheduler.dto.TransformTaskHistoryDto;
import com.kji.scheduler.dto.TransformTaskRequestDto;
import com.kji.scheduler.mapper.TransformAutoConfigMapper;
import com.kji.scheduler.mapper.TransformRuleMapper;
import com.kji.scheduler.mapper.TransformTaskMapper;

@Service
public class TransformTaskService {
	
	private final TransformTaskMapper mapper;
	private final RawDataService rawDataService;
	private final TransformRuleService transformRuleService;
	private final TransformRuleMapper transformRuleMapper;
	private final TransformAutoConfigMapper transformAutoConfigMapper;
	
	public TransformTaskService(
			TransformTaskMapper mapper,
			RawDataService rawDataService,
			TransformRuleService transformRuleService,
			TransformRuleMapper transformRuleMapper,
			TransformAutoConfigMapper transformAutoConfigMapper) {
		this.mapper = mapper;
		this.rawDataService = rawDataService;
		this.transformRuleService = transformRuleService;
		this.transformRuleMapper = transformRuleMapper;
		this.transformAutoConfigMapper = transformAutoConfigMapper;
	}
	
	/**
	 * 선택한 Raw Data의 수동 가공 작업을 대기 상태로 일괄 등록한다.
	 *
	 * @param request 가공 대상 목록 및 규칙 정보
	 * @return 등록된 가공 작업 식별자 목록
	 * @throws IllegalArgumentException 요청 정보나 가공 대상이 올바르지 않은 경우
	 * @throws IllegalStateException 가공 작업 등록에 실패한 경우
	 */
	@Transactional
	public List<Long> createManualTransformTasks(TransformTaskRequestDto request) {
		
		// 1. 요청 정보를 검증한다.
		if (request == null || request.getTransformRuleId() == null || request.getTransformRuleId() < 1) {
			throw new IllegalArgumentException("가공 규칙 식별자가 올바르지 않습니다.");
		}
		
		if (request.getRawDataIds() == null || request.getRawDataIds().isEmpty()) {
			throw new IllegalArgumentException("가공 대상 Raw Data를 선택해야 합니다.");
		}
		
		if (request.getRawDataIds().size() > 100) {
			throw new IllegalArgumentException("가공 작업은 한 번에 최대 100건까지 등록할 수 있습니다.");
		}
		
		// 2. 가공 대상 식별자와 중복 여부를 검증한다.
		Set<Long> rawDataIdSet = new HashSet<>();
		
		for (Long rawDataId : request.getRawDataIds()) {
			
			if (rawDataId == null || rawDataId < 1) {
				throw new IllegalArgumentException("Raw Data 식별자가 올바르지 않습니다.");
			}
			
			if (!rawDataIdSet.add(rawDataId)) {
				throw new IllegalArgumentException("중복된 Raw Data가 선택되었습니다. rawDataId: " + rawDataId);
			}
		}
		
		// 3. 가공 규칙의 현재 버전과 사용 여부를 확인한다.
		TransformRuleRequestDto ruleDetail = transformRuleService.getTransformRuleDetail(request.getTransformRuleId());
		
		if (!"Y".equals(ruleDetail.getRule().getEnabled())) {
			throw new IllegalArgumentException("사용 중지된 가공 규칙은 실행할 수 없습니다.");
		}
		
		String dataFormat = ruleDetail.getVersion().getDataFormat();

		if (!"JSON".equals(dataFormat) && !"XML".equals(dataFormat)) {
		    throw new IllegalArgumentException("지원하지 않는 가공 데이터 형식입니다: " + dataFormat);
		}
		
		Long transformRuleVersionId = ruleDetail.getVersion().getTransformRuleVersionId();
		
		// 4. 선택한 Raw Data의 존재 여부와 원본 응답을 검증한다.
		Long externalApiId = null;
		
		for (Long rawDataId : request.getRawDataIds()) {
			
			RawDataDetailDto rawData = rawDataService.getRawDataDetail(rawDataId);
			
			if (rawData.getResponseBody() == null || rawData.getResponseBody().isBlank()) {
				throw new IllegalArgumentException("가공할 Raw Data 원본 응답이 없습니다. rawDataId: " + rawDataId);
			}
			
			if (externalApiId == null) {
				externalApiId = rawData.getExternalApiId();
			} else if (!externalApiId.equals(rawData.getExternalApiId())) {
				throw new IllegalArgumentException("서로 다른 External API의 Raw Data는 함께 등록할 수 없습니다.");
			}
		}
		
		// 5. 동일 Raw Data와 현재 규칙 버전의 중복 가공 여부를 확인한다.
		for (Long rawDataId : request.getRawDataIds()) {
			
			long duplicateCount = mapper.countDuplicateTransformTask(rawDataId, transformRuleVersionId);
			
			if (duplicateCount > 0) {
				throw new IllegalArgumentException(
						"현재 가공 규칙 버전으로 이미 등록되었거나 가공 완료된 데이터입니다. rawDataId: " + rawDataId);
			}
		}
		
		// 6. 선택한 Raw Data별로 수동 가공 작업을 등록한다.
		List<Long> transformTaskIds = new ArrayList<>();
		
		for (Long rawDataId : request.getRawDataIds()) {
			
			TransformTaskDto task = new TransformTaskDto();
			task.setRawDataId(rawDataId);
			task.setTransformRuleVersionId(transformRuleVersionId);
			task.setRequestType("MANUAL");
			task.setStatus("PENDING");
			
			if (mapper.insertTransformTask(task) != 1 || task.getTransformTaskId() == null) {
				throw new IllegalStateException("가공 작업 등록에 실패했습니다. rawDataId: " + rawDataId);
			}
			
			transformTaskIds.add(task.getTransformTaskId());
		}
		
		// 7. 등록된 작업 식별자 목록을 반환한다.
		return transformTaskIds;
	}
	
	/**
	 * 실패한 가공 작업의 원본을 가공 규칙의 현재 버전으로 다시 등록한다.
	 * 실패한 작업은 이력으로 남기고 새 작업을 추가하며, 자동 적재 대상이면 적재까지 이어지게 한다.
	 *
	 * @param transformTaskId 실패한 가공 작업 식별자
	 * @return 새로 등록된 가공 작업 식별자
	 * @throws IllegalArgumentException 작업이 없거나 규칙이 사용 중지된 경우
	 * @throws IllegalStateException 실패한 작업이 아니거나, 이미 재가공했거나, 적재 모델의 규칙 버전이 다른 경우
	 */
	@Transactional
	public Long retryTransformTask(Long transformTaskId) {
		
		// 1. 실패한 가공 작업인지 확인한다.
		if (transformTaskId == null || transformTaskId < 1) {
			throw new IllegalArgumentException("가공 작업 식별자가 올바르지 않습니다.");
		}
		
		TransformTaskDto failedTask = mapper.findTransformTask(transformTaskId);
		
		if (failedTask == null) {
			throw new IllegalArgumentException("가공 작업을 찾을 수 없습니다. transformTaskId: " + transformTaskId);
		}
		
		if (!"FAILED".equals(failedTask.getStatus())) {
			throw new IllegalStateException("실패한 가공 작업만 재가공할 수 있습니다.");
		}
		
		// 2. 같은 원본의 재가공 요청이 동시에 들어와도 한 건만 등록되도록 원본을 잠근다.
		Long rawDataId = failedTask.getRawDataId();
		Long externalApiId = mapper.lockRawDataForRetry(rawDataId);
		
		if (externalApiId == null) {
			throw new IllegalStateException("가공할 Raw Data를 찾을 수 없습니다. rawDataId: " + rawDataId);
		}
		
		// 3. 실패한 작업이 사용한 가공 규칙의 현재 버전을 확인한다.
		TransformRuleVersionDto failedVersion =
				transformRuleMapper.findTransformRuleVersion(failedTask.getTransformRuleVersionId());
		
		if (failedVersion == null) {
			throw new IllegalStateException("가공 규칙 버전을 찾을 수 없습니다.");
		}
		
		TransformRuleRequestDto ruleDetail = transformRuleService.getTransformRuleDetail(failedVersion.getTransformRuleId());
		
		if (!"Y".equals(ruleDetail.getRule().getEnabled())) {
			throw new IllegalArgumentException("사용 중지된 가공 규칙은 실행할 수 없습니다.");
		}
		
		TransformRuleVersionDto currentVersion = ruleDetail.getVersion();
		Long transformRuleVersionId = currentVersion.getTransformRuleVersionId();
		
		// 4. 현재 버전으로 대기, 실행 중이거나 성공한 작업이 있으면 다시 등록하지 않는다.
		if (mapper.countDuplicateTransformTask(rawDataId, transformRuleVersionId) > 0) {
			throw new IllegalStateException("이미 재가공한 건입니다.\n현재 가공 규칙 버전의 작업을 확인하세요.");
		}
		
		// 5. 자동 적재로 이어질 적재 모델 버전을 확인한다.
		Long analysisModelVersionId = findRetryLoadModelVersionId(
				rawDataId, externalApiId, failedVersion.getTransformRuleId(), currentVersion);
		
		// 6. 현재 버전의 새 가공 작업을 대기 상태로 등록한다.
		TransformTaskDto task = new TransformTaskDto();
		task.setRawDataId(rawDataId);
		task.setTransformRuleVersionId(transformRuleVersionId);
		task.setAnalysisModelVersionId(analysisModelVersionId);
		task.setRequestType("MANUAL");
		task.setStatus("PENDING");
		
		if (mapper.insertTransformTask(task) != 1 || task.getTransformTaskId() == null) {
			throw new IllegalStateException("재가공 작업 등록에 실패했습니다. rawDataId: " + rawDataId);
		}
		
		return task.getTransformTaskId();
	}
	
	/**
	 * 재가공 결과를 자동 적재할 적재 모델 버전을 조회한다.
	 * 사용 중인 적재 모델이 연결되어 있는데 가공 규칙 버전이 다르면 가공만 되고 적재되지 않으므로 등록을 막는다.
	 *
	 * @param rawDataId Raw Data 식별자
	 * @param externalApiId Raw Data를 수집한 External API 식별자
	 * @param transformRuleId 가공 규칙 식별자
	 * @param currentVersion 가공 규칙의 현재 버전
	 * @return 적재 모델 버전 식별자. 사용 중인 적재 모델이 연결되어 있지 않으면 null
	 */
	private Long findRetryLoadModelVersionId(Long rawDataId, Long externalApiId, Long transformRuleId,
			TransformRuleVersionDto currentVersion) {
		
		// 1. 현재 규칙 버전과 일치하는 적재 모델 버전이 있으면 사용한다.
		Long analysisModelVersionId = transformAutoConfigMapper.findEnabledAutoLoadModelVersionId(
				rawDataId, currentVersion.getTransformRuleVersionId());
		
		if (analysisModelVersionId != null) {
			return analysisModelVersionId;
		}
		
		// 2. 사용 중인 적재 모델이 다른 규칙 버전에 연결되어 있으면 수정할 내용을 안내한다.
		for (TransformAutoConfigDto config : transformAutoConfigMapper.findTransformAutoConfigList(externalApiId)) {
			
			if (transformRuleId.equals(config.getTransformRuleId())
					&& "Y".equals(config.getEnabled())
					&& config.getAnalysisModelId() != null
					&& "Y".equals(config.getAnalysisModelEnabled())) {
				throw new IllegalStateException(String.format(
						"가공 규칙은 v%d인데 적재 모델은 v%d이라 재가공할 수 없습니다.\n"
								+ "적재 모델(%s)을 v%d로 변경한 뒤 다시 시도하세요.",
						currentVersion.getVersionNo(), config.getAnalysisModelTransformRuleVersionNo(),
						config.getAnalysisModelName(), currentVersion.getVersionNo()));
			}
		}
		
		return null;
	}
	
	/**
	 * Raw Data의 전체 가공 작업 이력을 조회한다.
	 *
	 * @param rawDataId Raw Data 식별자
	 * @return 가공 작업 이력 목록
	 * @throws IllegalArgumentException Raw Data 식별자가 올바르지 않은 경우
	 */
	@Transactional(readOnly = true)
	public List<TransformTaskHistoryDto> getTransformTaskHistory(Long rawDataId) {
		
		// 1. Raw Data 식별자를 검증한다.
		if (rawDataId == null || rawDataId < 1) {
			throw new IllegalArgumentException("Raw Data 식별자가 올바르지 않습니다.");
		}
		
		// 2. Raw Data의 가공 작업 이력을 조회한다.
		return mapper.findTransformTaskHistory(rawDataId);
	}
	
}

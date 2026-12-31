package com.kji.scheduler.service;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kji.scheduler.dto.AnalysisLoadHistoryDto;
import com.kji.scheduler.dto.AnalysisLoadHistoryPageDto;
import com.kji.scheduler.dto.AnalysisLoadHistorySearchDto;
import com.kji.scheduler.dto.AnalysisLoadListDto;
import com.kji.scheduler.dto.AnalysisLoadPageDto;
import com.kji.scheduler.dto.AnalysisLoadRequestDto;
import com.kji.scheduler.dto.AnalysisLoadRetryDto;
import com.kji.scheduler.dto.AnalysisLoadSearchDto;
import com.kji.scheduler.dto.AnalysisModelDto;
import com.kji.scheduler.dto.AnalysisModelVersionDto;
import com.kji.scheduler.mapper.AnalysisLoadMapper;
import com.kji.scheduler.mapper.AnalysisModelMapper;

@Service
public class AnalysisLoadService {

	private static final Set<String> LOAD_SEARCH_STATUSES =
			Set.of("ALL", "UNREGISTERED", "PENDING", "RUNNING", "SUCCESS", "FAILED");
	
	private static final Set<String> LOAD_HISTORY_STATUSES =
			Set.of("PENDING", "RUNNING", "SUCCESS", "FAILED");
	
	private final AnalysisLoadMapper analysisLoadMapper;
	private final AnalysisModelMapper analysisModelMapper;
	
	public AnalysisLoadService(
			AnalysisLoadMapper analysisLoadMapper,
			AnalysisModelMapper analysisModelMapper) {
		this.analysisLoadMapper = analysisLoadMapper;
		this.analysisModelMapper = analysisModelMapper;
	}
	
	/**
	 * 선택한 적재 모델의 정보와 가공 결과, 적재 상태를 함께 조회한다.
	 *
	 * @param searchDto 적재 모델 식별자, 기간, 적재 상태, 적재 방식 및 페이징 정보
	 * @return 적재 모델 정보와 적재 대상 목록
	 */
	@Transactional(readOnly = true)
	public AnalysisLoadPageDto getAnalysisLoadList(AnalysisLoadSearchDto searchDto) {
		
		// 1. 검색조건을 검증한다.
		if (searchDto == null || searchDto.getAnalysisModelId() == null
				|| searchDto.getAnalysisModelId() < 1) {
			throw new IllegalArgumentException("데이터 적재 모델을 선택해주세요.");
		}
		
		if (searchDto.getPage() < 1) {
			throw new IllegalArgumentException("페이지 번호는 1 이상이어야 합니다.");
		}
		
		if (searchDto.getSize() < 1 || searchDto.getSize() > 100) {
			throw new IllegalArgumentException("페이지당 조회 건수는 1~100 사이여야 합니다.");
		}
		
		if (searchDto.getStartDate() != null && searchDto.getEndDate() != null
				&& searchDto.getStartDate().isAfter(searchDto.getEndDate())) {
			throw new IllegalArgumentException("시작일은 종료일보다 늦을 수 없습니다.");
		}

		String loadStatus = searchDto.getLoadStatus();
		if (loadStatus != null && !LOAD_SEARCH_STATUSES.contains(loadStatus)) {
			throw new IllegalArgumentException("지원하지 않는 적재 상태 조회 조건입니다.");
		}

		String loadMode = searchDto.getLoadMode();
		if (loadMode != null && !"AUTO".equals(loadMode) && !"MANUAL".equals(loadMode)) {
			throw new IllegalArgumentException("지원하지 않는 적재 방식 조회 조건입니다.");
		}
		
		// 2. 적재 모델 기본 정보를 조회한다.
		AnalysisModelDto model = analysisModelMapper.findAnalysisModel(searchDto.getAnalysisModelId());
		
		if (model == null) {
			throw new IllegalArgumentException("데이터 적재 모델을 찾을 수 없습니다.");
		}
		
		if (!"Y".equals(model.getEnabled())) {
			throw new IllegalArgumentException("사용 중지된 데이터 적재 모델입니다.");
		}
		
		// 3. 현재 적재 모델 버전을 확인한다.
		AnalysisModelVersionDto version = analysisModelMapper.findCurrentAnalysisModelVersion(model.getAnalysisModelId());
		
		if (version == null) {
			throw new IllegalStateException("현재 데이터 적재 모델 버전을 찾을 수 없습니다.");
		}
		
		// 4. 연결된 가공 규칙 버전 번호를 조회한다.
		Integer transformVersionNo = analysisLoadMapper.findTransformRuleVersionNo(version.getTransformRuleVersionId());
		
		if (transformVersionNo == null) {
			throw new IllegalStateException("연결된 가공 규칙 버전 정보를 찾을 수 없습니다.");
		}
		
		// 5. 검색 기간을 조회 일시 범위로 변환한다.
		LocalDateTime startAt = searchDto.getStartDate() != null
				? searchDto.getStartDate().atStartOfDay()
				: null;
		
		LocalDateTime endAt = searchDto.getEndDate() != null
				? searchDto.getEndDate().plusDays(1).atStartOfDay()
				: null;
		
		// 6. 가공 결과와 적재 작업 상태를 조회한다.
		List<AnalysisLoadListDto> content = analysisLoadMapper.findAnalysisLoadList(
				searchDto,
				version.getTransformRuleId(),
				version.getAnalysisModelVersionId(),
				version.getTransformRuleVersionId(),
				startAt,
				endAt);
		
		// 7. 동일한 검색조건으로 전체 건수를 조회한다.
		long totalCount = analysisLoadMapper.countAnalysisLoadList(
				searchDto,
				version.getTransformRuleId(),
				version.getAnalysisModelVersionId(),
				version.getTransformRuleVersionId(),
				startAt,
				endAt);
		
		// 8. 모델 정보와 적재 대상 목록을 하나의 응답으로 반환한다.
		return new AnalysisLoadPageDto(
				model,
				version,
				transformVersionNo,
				content,
				totalCount,
				searchDto.getPage(),
				searchDto.getSize());
	}
	
	/**
	 * 선택한 가공 결과에 대해 데이터 적재 작업을 등록한다.
	 *
	 * @param request 적재 모델과 가공 결과 식별자 목록
	 * @return 등록된 적재 작업 건수
	 */
	@Transactional
	public int createAnalysisLoadSources(AnalysisLoadRequestDto request) {
		
		// 1. 필수 요청 정보를 검증한다.
		if (request == null || request.getAnalysisModelId() == null || request.getAnalysisModelId() < 1) {
			throw new IllegalArgumentException("데이터 적재 모델을 선택해주세요.");
		}
		
		List<Long> resultIds = request.getTransformResultIds();
		
		if (resultIds == null || resultIds.isEmpty()) {
			throw new IllegalArgumentException("적재할 가공 결과를 선택해주세요.");
		}
		
		if (resultIds.size() > 100) {
			throw new IllegalArgumentException("적재 작업은 한 번에 최대 100건까지 등록할 수 있습니다.");
		}
		
		// 2. 중복된 가공 결과 식별자가 있는지 확인한다.
		Set<Long> resultIdSet = new HashSet<>();
		
		for (Long resultId : resultIds) {
			if (resultId == null || resultId < 1) {
				throw new IllegalArgumentException("가공 결과 식별자가 올바르지 않습니다.");
			}
			
			if (!resultIdSet.add(resultId)) {
				throw new IllegalArgumentException("중복된 가공 결과가 선택되었습니다. transformResultId: " + resultId);
			}
		}
		
		// 3. 적재 모델의 존재 여부와 사용 상태를 확인한다.
		AnalysisModelDto model = analysisModelMapper.findAnalysisModel(request.getAnalysisModelId());
		
		if (model == null) {
			throw new IllegalArgumentException("데이터 적재 모델을 찾을 수 없습니다.");
		}
		
		if (!"Y".equals(model.getEnabled())) {
			throw new IllegalArgumentException("사용 중지된 데이터 적재 모델은 실행할 수 없습니다.");
		}
		
		// 4. 작업 등록 시점의 모델 버전을 확정한다.
		AnalysisModelVersionDto version = analysisModelMapper.findCurrentAnalysisModelVersion(model.getAnalysisModelId());
		
		if (version == null) {
			throw new IllegalStateException("현재 데이터 적재 모델 버전을 찾을 수 없습니다.");
		}
		
		// 5. 가공 결과별로 대기 작업을 등록한다.
		int registeredCount = 0;
		
		for (Long resultId : resultIds) {
			int inserted = analysisLoadMapper.insertAnalysisLoadSource(
					version.getAnalysisModelVersionId(),
					version.getTransformRuleVersionId(),
					resultId);
			
			if (inserted != 1) {
				throw new IllegalArgumentException("적재 모델과 일치하는 가공 완료 결과가 아닙니다. transformResultId: " + resultId);
			}
			
			registeredCount++;
		}
		
		// 6. 등록된 적재 작업 건수를 반환한다.
		return registeredCount;
	}
	
	/**
	 * 실패한 적재 작업을 적재 모델의 현재 버전으로 다시 적재하도록 대기 상태로 등록한다.
	 * 적재 저장은 한 트랜잭션이라 실패한 작업이 대상 테이블에 남긴 행은 없다.
	 *
	 * @param analysisLoadSourceId 실패한 적재 작업 식별자
	 * @throws IllegalArgumentException 적재 작업이 없는 경우
	 * @throws IllegalStateException 재적재할 수 없는 상태인 경우
	 */
	@Transactional
	public void retryAnalysisLoad(Long analysisLoadSourceId) {
		
		// 1. 같은 원본의 재적재 요청이 동시에 들어와도 한 건만 처리되도록 원본을 잠근다.
		if (analysisLoadSourceId == null || analysisLoadSourceId < 1) {
			throw new IllegalArgumentException("적재 작업 식별자가 올바르지 않습니다.");
		}
		
		if (analysisLoadMapper.lockRawDataForRetry(analysisLoadSourceId) == null) {
			throw new IllegalArgumentException("적재 작업을 찾을 수 없습니다. analysisLoadSourceId: " + analysisLoadSourceId);
		}
		
		// 2. 잠근 뒤의 작업 상태와 적재 모델의 현재 버전을 확인한다.
		AnalysisLoadRetryDto source = analysisLoadMapper.findRetryLoadSource(analysisLoadSourceId);
		
		if (source == null) {
			throw new IllegalStateException("적재 모델의 현재 버전 정보를 찾을 수 없습니다.");
		}
		
		if (!"FAILED".equals(source.getStatus())) {
			throw new IllegalStateException("실패한 적재 작업만 재적재할 수 있습니다.");
		}
		
		// 3. 같은 원본을 이미 다시 적재했거나 적재할 예정이면 등록하지 않는다.
		if (analysisLoadMapper.countReloadedSources(
				analysisLoadSourceId,
				source.getAnalysisModelId(),
				source.getRawDataId(),
				source.getCurrentModelVersionId()) > 0) {
			throw new IllegalStateException("이미 다시 적재한 건입니다.\n같은 Raw Data ID의 다른 적재 작업을 확인하세요.");
		}
		
		// 4. 적재 모델을 사용할 수 있는지 확인한다.
		if (!"Y".equals(source.getModelEnabled())) {
			throw new IllegalStateException(String.format(
					"적재 모델(%s)이 사용 중지 상태라 재적재할 수 없습니다.\n적재 모델을 사용으로 변경한 뒤 다시 시도하세요.",
					source.getModelName()));
		}
		
		// 5. 저장된 가공 결과가 현재 적재 모델의 가공 규칙 버전과 다르면 가공부터 다시 해야 한다.
		if (!source.getTransformRuleVersionId().equals(source.getCurrentTransformRuleVersionId())) {
			throw new IllegalStateException(String.format(
					"가공 결과는 규칙 v%d인데 적재 모델은 규칙 v%d를 사용해 재적재할 수 없습니다.\n"
							+ "가공 대상 관리에서 다시 가공한 뒤 적재 대상 관리에서 등록하세요.",
					source.getTransformRuleVersionNo(),
					source.getCurrentTransformRuleVersionNo()));
		}
		
		// 6. 적재 모델 버전이 그대로면 실패한 작업을 대기로 되돌리고, 바뀌었으면 현재 버전의 새 작업을 등록한다.
		int registeredCount = source.getAnalysisModelVersionId().equals(source.getCurrentModelVersionId())
				? analysisLoadMapper.resetFailedLoad(analysisLoadSourceId)
				: analysisLoadMapper.insertAnalysisLoadSource(
						source.getCurrentModelVersionId(),
						source.getCurrentTransformRuleVersionId(),
						source.getTransformResultId());
		
		if (registeredCount != 1) {
			throw new IllegalStateException("재적재할 가공 결과를 찾을 수 없습니다. analysisLoadSourceId: " + analysisLoadSourceId);
		}
	}
	
	/**
	 * 검색 조건에 맞는 적재 실행 이력을 조회한다.
	 *
	 * @param searchDto 적재 실행 이력 검색 조건
	 * @return 페이지 정보를 포함한 적재 실행 이력
	 * @throws IllegalArgumentException 검색 조건이나 페이징 값이 올바르지 않은 경우
	 */
	@Transactional(readOnly = true)
	public AnalysisLoadHistoryPageDto getAnalysisLoadHistory(AnalysisLoadHistorySearchDto searchDto) {
		
		// 1. 검색 조건과 페이징 값을 검증한다.
		if (searchDto.getPage() < 1) {
			throw new IllegalArgumentException("페이지 번호는 1 이상이어야 합니다.");
		}
		
		if (searchDto.getSize() < 1 || searchDto.getSize() > 100) {
			throw new IllegalArgumentException("페이지당 조회 건수는 1~100 사이여야 합니다.");
		}
		
		if (searchDto.getStatus() != null && !searchDto.getStatus().isBlank()
				&& !LOAD_HISTORY_STATUSES.contains(searchDto.getStatus())) {
			throw new IllegalArgumentException("적재 상태가 올바르지 않습니다. status: " + searchDto.getStatus());
		}
		
		if (searchDto.getStartDate() != null && searchDto.getEndDate() != null
				&& searchDto.getStartDate().isAfter(searchDto.getEndDate())) {
			throw new IllegalArgumentException("시작일은 종료일보다 늦을 수 없습니다.");
		}
		
		// 2. 종료일이 있으면 조회 종료 시각을 다음 날로 계산한다.
		if (searchDto.getEndDate() != null) {
			searchDto.setEndDateExclusive(searchDto.getEndDate().plusDays(1));
		}
		
		// 3. 검색조건으로 적재 실행 이력을 조회한다.
		List<AnalysisLoadHistoryDto> content = analysisLoadMapper.findAnalysisLoadHistory(searchDto);
		
		// 4. 동일한 검색조건의 전체 적재 실행 이력 건수를 조회한다.
		long totalCount = analysisLoadMapper.countAnalysisLoadHistory(searchDto);
		
		// 5. 조회 결과와 페이징 정보를 반환한다.
		return new AnalysisLoadHistoryPageDto(
				content,
				totalCount,
				searchDto.getPage(),
				searchDto.getSize()
		);
		
	}
	
}

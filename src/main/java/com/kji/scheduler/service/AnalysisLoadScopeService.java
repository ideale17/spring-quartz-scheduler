package com.kji.scheduler.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kji.scheduler.dto.AnalysisLoadScopeSourceDto;
import com.kji.scheduler.dto.AnalysisLoadScopeTargetDto;
import com.kji.scheduler.dto.AnalysisModelDto;
import com.kji.scheduler.mapper.AnalysisLoadMapper;
import com.kji.scheduler.mapper.AnalysisModelMapper;

/**
 * 범위 교체(REPLACE_SCOPE) 모델에서 같은 범위를 다시 적재한 경우 이전 적재분을 정리한다.
 *
 * 같은 범위 키를 가진 적재 중, 범위를 끝까지 받아 모두 적재한 가장 최근 실행 묶음만 남기고
 * 그보다 이전 실행 묶음의 업무 테이블 행을 삭제한 뒤 적재 단위를 교체됨으로 표시한다.
 * 여러 번 실행해도 결과가 같도록 작성한다.
 */
@Service
public class AnalysisLoadScopeService {
	
	private static final Comparator<ChainInfo> CHAIN_ORDER =
			Comparator.comparing((ChainInfo chain) -> chain.startedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
					.thenComparing(chain -> chain.chainId, Comparator.nullsFirst(Comparator.naturalOrder()));
	
	private final AnalysisLoadMapper mapper;
	private final AnalysisModelMapper modelMapper;
	private final AnalysisTargetTablePolicy targetTablePolicy;
	
	public AnalysisLoadScopeService(
			AnalysisLoadMapper mapper,
			AnalysisModelMapper modelMapper,
			AnalysisTargetTablePolicy targetTablePolicy) {
		this.mapper = mapper;
		this.modelMapper = modelMapper;
		this.targetTablePolicy = targetTablePolicy;
	}
	
	/**
	 * 같은 범위에 실행 묶음이 둘 이상이거나 같은 원본이 여러 번 적재된 범위를 조회한다.
	 *
	 * @param limit 최대 조회 건수
	 * @return 정리 대상 모델과 범위 키 목록
	 */
	@Transactional(readOnly = true)
	public List<AnalysisLoadScopeTargetDto> findCleanupTargets(int limit) {
		
		// 1. 조회 건수를 검증한다.
		if (limit < 1 || limit > 1000) {
			throw new IllegalArgumentException("범위 정리 대상 조회 건수는 1~1000 사이여야 합니다.");
		}
		
		// 2. 정리 대상 범위를 조회한다.
		return mapper.findScopeCleanupTargets(limit);
	}
	
	/**
	 * 한 범위의 이전 적재분을 정리한다.
	 *
	 * @param analysisModelId 모델 식별자
	 * @param scopeHash 범위 해시
	 * @return 교체 처리한 적재 단위 수
	 */
	@Transactional
	public int cleanupScope(Long analysisModelId, String scopeHash) {
		
		// 1. 정리 중 같은 범위의 적재 단위가 바뀌지 않도록 잠근다.
		mapper.lockScopeLoadSources(analysisModelId, scopeHash);
		
		// 2. 같은 범위의 교체 전 적재 단위를 조회한다.
		List<AnalysisLoadScopeSourceDto> sources = mapper.findScopeLoadSources(analysisModelId, scopeHash);
		
		if (sources.isEmpty()) {
			return 0;
		}
		
		// 3. 적재 단위를 실행 묶음별로 나눈다.
		Map<String, ChainInfo> chains = new LinkedHashMap<>();
		
		for (AnalysisLoadScopeSourceDto source : sources) {
			// 실행 묶음이 처음 나오면 새로 만들어 넣고, 이미 있으면 기존 묶음을 꺼낸다.
			ChainInfo chain = chains.computeIfAbsent(source.getScopeChainId(), id -> new ChainInfo(id, source.getChainStartedAt()));
			chain.combinationNos.add(source.getCombinationNo() == null ? 0 : source.getCombinationNo());
			
			if ("SUCCESS".equals(source.getStatus())) {
				chain.successSourceIds.add(source.getAnalysisLoadSourceId());
			}
		}
		
		// 4. 범위를 끝까지 받아 모두 적재한 실행 묶음 중 가장 최근 묶음을 고른다.
		ChainInfo latestComplete = null;
		
		for (ChainInfo chain : chains.values()) {
			if (chain.chainId == null || chain.successSourceIds.isEmpty()) {
				continue;
			}
			
			boolean complete = mapper.isScopeChainComplete(
					analysisModelId,
					chain.chainId,
					chain.combinationNos,
					chain.combinationNos.last());
			
			if (complete && (latestComplete == null || CHAIN_ORDER.compare(chain, latestComplete) > 0)) {
				latestComplete = chain;
			}
		}
		
		// 5. 교체할 적재 단위와 대신 남는 적재 단위를 정한다.
		Map<Long, Long> replacements = new LinkedHashMap<>();
		
		// 5-1. 같은 원본을 여러 번 적재한 경우 가장 최근 적재만 남긴다.
		Map<Long, Long> latestByRawData = new HashMap<>();
		
		for (AnalysisLoadScopeSourceDto source : sources) {
			if ("SUCCESS".equals(source.getStatus())) {
				latestByRawData.merge(source.getRawDataId(), source.getAnalysisLoadSourceId(), Math::max);
			}
		}
		
		for (AnalysisLoadScopeSourceDto source : sources) {
			Long latestId = latestByRawData.get(source.getRawDataId());
			
			if ("SUCCESS".equals(source.getStatus()) && !source.getAnalysisLoadSourceId().equals(latestId)) {
				replacements.put(source.getAnalysisLoadSourceId(), latestId);
			}
		}
		
		// 5-2. 완료된 최근 실행 묶음보다 이전 묶음의 적재는 모두 교체한다.
		if (latestComplete != null) {
			Long replacedBy = latestComplete.successSourceIds.stream()
					.filter(id -> !replacements.containsKey(id))
					.findFirst()
					.orElseThrow();
			
			for (AnalysisLoadScopeSourceDto source : sources) {
				ChainInfo chain = chains.get(source.getScopeChainId());
				
				if ("SUCCESS".equals(source.getStatus())
						&& chain != latestComplete
						&& CHAIN_ORDER.compare(chain, latestComplete) < 0) {
					replacements.putIfAbsent(source.getAnalysisLoadSourceId(), replacedBy);
				}
			}
		}
		
		if (replacements.isEmpty()) {
			return 0;
		}
		
		// 6. 모델의 적재 대상 테이블을 확인한다. 적재와 같은 허용 규칙을 통과한 테이블에서만 삭제한다.
		AnalysisModelDto model = modelMapper.findAnalysisModel(analysisModelId);
		
		if (model == null) {
			throw new IllegalStateException("데이터 적재 모델을 찾을 수 없습니다. analysisModelId: " + analysisModelId);
		}
		
		targetTablePolicy.validate(model.getTargetSchema(), model.getTargetTable());
		
		String target = AnalysisTargetTablePolicy.qualifiedName(model.getTargetSchema(), model.getTargetTable());
		
		// 7. 업무 테이블 행을 삭제하고 적재 단위를 교체됨으로 표시한다.
		int replacedCount = 0;
		
		for (Map.Entry<Long, Long> replacement : replacements.entrySet()) {
			mapper.deleteLoadRowsByLoadSource(target, replacement.getKey());
			
			if (mapper.markLoadReplaced(replacement.getKey(), replacement.getValue()) != 1) {
				throw new IllegalStateException("적재 단위 교체 표시에 실패했습니다. analysisLoadSourceId: " + replacement.getKey());
			}
			
			replacedCount++;
		}
		
		return replacedCount;
	}
	
	/**
	 * 같은 범위의 실행 묶음별 정보를 담는다.
	 */
	private static class ChainInfo {
		
		private final String chainId;
		private final LocalDateTime startedAt;
		private final TreeSet<Integer> combinationNos = new TreeSet<>();
		private final List<Long> successSourceIds = new ArrayList<>();
		
		private ChainInfo(String chainId, LocalDateTime startedAt) {
			this.chainId = chainId;
			this.startedAt = startedAt;
		}
	}
	
}

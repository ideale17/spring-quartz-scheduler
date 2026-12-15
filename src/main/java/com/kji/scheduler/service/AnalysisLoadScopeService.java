package com.kji.scheduler.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kji.scheduler.dto.AnalysisLoadChainStatusDto;
import com.kji.scheduler.dto.AnalysisLoadScopeSourceDto;
import com.kji.scheduler.dto.AnalysisLoadScopeTargetDto;
import com.kji.scheduler.dto.AnalysisModelDto;
import com.kji.scheduler.mapper.AnalysisLoadMapper;
import com.kji.scheduler.mapper.AnalysisModelMapper;

/**
 * 범위 교체(REPLACE_SCOPE) 모델에서 같은 범위를 다시 적재한 경우 이전 적재분을 정리한다.
 *
 * 같은 범위 키를 가진 적재 중, 완료된(성공한 실행이 있고 받은 원본을 모두 적재한) 가장 최근 실행 묶음만 남기고
 * 그보다 이전 실행 묶음의 업무 테이블 행을 삭제한 뒤 적재 단위를 교체됨으로 표시한다.
 * 새 묶음이 완료되기 전에는 이전 적재분을 지우지 않는다. 여러 번 실행해도 결과가 같다.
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
	 * 같은 범위를 서로 다른 실행 묶음이 적재한 범위를 조회한다.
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
		
		// 2. 같은 범위의 적재 단위를 실행 묶음별로 나눈다.
		Collection<ChainInfo> chains = groupByChain(mapper.findScopeLoadSources(analysisModelId, scopeHash));
		
		// 3. 완료된 실행 묶음 중 가장 최근 묶음을 찾는다. 없으면 아무것도 지우지 않는다.
		ChainInfo latestComplete = findLatestCompleteChain(analysisModelId, chains);
		
		if (latestComplete == null) {
			return 0;
		}
		
		// 4. 가장 최근 완료 묶음보다 먼저 시작한 묶음의 적재를 교체한다.
		List<ChainInfo> olderChains = new ArrayList<>();
		
		for (ChainInfo chain : chains) {
			if (CHAIN_ORDER.compare(chain, latestComplete) < 0) {
				olderChains.add(chain);
			}
		}
		
		return replaceOlderChains(analysisModelId, olderChains, latestComplete.sourceIds.get(0));
	}
	
	/**
	 * 적재 단위 목록을 실행 묶음별로 모은다.
	 *
	 * @param sources 같은 범위의 적재 단위 목록
	 * @return 실행 묶음 목록
	 */
	private Collection<ChainInfo> groupByChain(List<AnalysisLoadScopeSourceDto> sources) {
		
		Map<String, ChainInfo> chains = new LinkedHashMap<>();
		
		for (AnalysisLoadScopeSourceDto source : sources) {
			// 실행 묶음이 처음 나오면 새로 만들어 넣고, 이미 있으면 기존 묶음을 꺼낸다.
			ChainInfo chain = chains.computeIfAbsent(source.getScopeChainId(), id -> new ChainInfo(id, source.getChainStartedAt()));
			chain.sourceIds.add(source.getAnalysisLoadSourceId());
		}
		
		return chains.values();
	}
	
	/**
	 * 완료된 실행 묶음 중 가장 최근에 시작한 묶음을 찾는다.
	 * 완료: 묶음에 성공한 실행이 있고, 묶음이 받은 원본을 모두 이 모델로 적재했다.
	 *
	 * @param analysisModelId 모델 식별자
	 * @param chains 실행 묶음 목록
	 * @return 가장 최근 완료 묶음. 없으면 null
	 */
	private ChainInfo findLatestCompleteChain(Long analysisModelId, Collection<ChainInfo> chains) {
		
		ChainInfo latestComplete = null;
		
		for (ChainInfo chain : chains) {
			AnalysisLoadChainStatusDto status = mapper.findChainLoadStatus(analysisModelId, chain.chainId);
			
			if (status == null || !status.isComplete()) {
				continue;
			}
			
			if (latestComplete == null || CHAIN_ORDER.compare(chain, latestComplete) > 0) {
				latestComplete = chain;
			}
		}
		
		return latestComplete;
	}
	
	/**
	 * 이전 실행 묶음의 업무 테이블 행을 삭제하고 적재 단위를 교체됨으로 표시한다.
	 *
	 * @param analysisModelId 모델 식별자
	 * @param olderChains 교체할 실행 묶음 목록
	 * @param replacedBy 대신 남는 적재 단위 식별자
	 * @return 교체 처리한 적재 단위 수
	 */
	private int replaceOlderChains(Long analysisModelId, List<ChainInfo> olderChains, Long replacedBy) {
		
		if (olderChains.isEmpty()) {
			return 0;
		}
		
		// 1. 모델의 적재 대상 테이블을 확인한다. 적재와 같은 허용 규칙을 통과한 테이블에서만 삭제한다.
		AnalysisModelDto model = modelMapper.findAnalysisModel(analysisModelId);
		
		if (model == null) {
			throw new IllegalStateException("데이터 적재 모델을 찾을 수 없습니다. analysisModelId: " + analysisModelId);
		}
		
		targetTablePolicy.validate(model.getTargetSchema(), model.getTargetTable());
		
		String target = AnalysisTargetTablePolicy.qualifiedName(model.getTargetSchema(), model.getTargetTable());
		
		// 2. 업무 테이블 행을 삭제하고 적재 단위를 교체됨으로 표시한다.
		int replacedCount = 0;
		
		for (ChainInfo chain : olderChains) {
			for (Long sourceId : chain.sourceIds) {
				mapper.deleteLoadRowsByLoadSource(target, sourceId);
				
				if (mapper.markLoadReplaced(sourceId, replacedBy) != 1) {
					throw new IllegalStateException("적재 단위 교체 표시에 실패했습니다. analysisLoadSourceId: " + sourceId);
				}
				
				replacedCount++;
			}
		}
		
		return replacedCount;
	}
	
	/**
	 * 같은 범위의 실행 묶음별 정보를 담는다.
	 */
	private static class ChainInfo {
		
		private final String chainId;
		private final LocalDateTime startedAt;
		private final List<Long> sourceIds = new ArrayList<>();
		
		private ChainInfo(String chainId, LocalDateTime startedAt) {
			this.chainId = chainId;
			this.startedAt = startedAt;
		}
	}
	
}

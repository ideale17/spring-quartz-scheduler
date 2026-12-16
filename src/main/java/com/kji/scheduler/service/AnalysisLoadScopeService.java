package com.kji.scheduler.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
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
	
	private final AnalysisLoadMapper mapper;
	private final AnalysisModelMapper modelMapper;
	private final AnalysisTargetTablePolicy targetTablePolicy;
	
	// 지난번에 조회한 마지막 범위. 다음 조회는 이 범위 다음부터 시작한다(서버를 재시작하면 처음부터).
	private Long lastModelId;
	private String lastScopeHash;
	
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
	 * 지난번에 조회한 마지막 범위 다음부터 조회하고, 끝까지 조회했으면 처음부터 다시 조회한다.
	 * 정리하지 못하고 남는 범위(새 묶음이 완료되지 않은 범위)가 있어도 다른 범위가 차례대로 정리된다.
	 *
	 * @param limit 최대 조회 건수
	 * @return 정리 대상 모델과 범위 키 목록
	 */
	@Transactional(readOnly = true)
	public synchronized List<AnalysisLoadScopeTargetDto> findCleanupTargets(int limit) {
		
		// 1. 조회 건수를 검증한다.
		if (limit < 1 || limit > 1000) {
			throw new IllegalArgumentException("범위 정리 대상 조회 건수는 1~1000 사이여야 합니다.");
		}
		
		// 2. 지난번에 조회한 마지막 범위 다음부터 정리 대상 범위를 조회한다.
		List<AnalysisLoadScopeTargetDto> targets = mapper.findScopeCleanupTargets(lastModelId, lastScopeHash, limit);
		
		// 3. 끝까지 조회해서 더 없으면 처음부터 다시 조회한다.
		if (targets.isEmpty() && lastModelId != null) {
			targets = mapper.findScopeCleanupTargets(null, null, limit);
		}
		
		// 4. 이번에 조회한 마지막 범위를 기억한다.
		if (targets.isEmpty()) {
			lastModelId = null;
			lastScopeHash = null;
		} else {
			AnalysisLoadScopeTargetDto last = targets.get(targets.size() - 1);
			lastModelId = last.getAnalysisModelId();
			lastScopeHash = last.getScopeHash();
		}
		
		return targets;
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
		
		// 2. 같은 범위의 적재 단위를 조회한다.
		List<AnalysisLoadScopeSourceDto> sources = mapper.findScopeLoadSources(analysisModelId, scopeHash);
		
		// 3. 적재 단위를 실행 묶음별로 나눈다.
		Map<String, ChainInfo> chains = new LinkedHashMap<>();
		
		for (AnalysisLoadScopeSourceDto source : sources) {
			String chainId = source.getScopeChainId();
			LocalDateTime startedAt = source.getChainStartedAt();
			
			// 실행 묶음이 처음 나오면 새로 만들어 넣고, 이미 있으면 기존 묶음을 꺼낸다.
			ChainInfo chain = chains.computeIfAbsent(chainId, id -> new ChainInfo(id, startedAt));
			chain.sourceIds.add(source.getAnalysisLoadSourceId());
		}
		
		// 4. 완료된 실행 묶음 중 가장 최근 묶음을 찾는다.
		ChainInfo latestComplete = null;
		
		for (ChainInfo chain : chains.values()) {
			AnalysisLoadChainStatusDto status = mapper.findChainLoadStatus(analysisModelId, chain.chainId);
			
			// 완료: 묶음에 성공한 실행이 있고, 받은 원본을 모두 이 모델로 적재했다.
			boolean complete = status.getSuccessExecutionCount() > 0
					&& status.getReceivedCount() == status.getLoadedCount();
			
			if (complete && (latestComplete == null || chain.startedAt.isAfter(latestComplete.startedAt))) {
				latestComplete = chain;
			}
		}
		
		// 완료된 묶음이 없으면 아무것도 지우지 않는다.
		if (latestComplete == null) {
			return 0;
		}
		
		// 5. 모델의 적재 대상 테이블을 확인한다. 적재와 같은 허용 규칙을 통과한 테이블에서만 삭제한다.
		AnalysisModelDto model = modelMapper.findAnalysisModel(analysisModelId);
		
		if (model == null) {
			throw new IllegalStateException("데이터 적재 모델을 찾을 수 없습니다. analysisModelId: " + analysisModelId);
		}
		
		targetTablePolicy.validate(model.getTargetSchema(), model.getTargetTable());
		
		String target = AnalysisTargetTablePolicy.qualifiedName(model.getTargetSchema(), model.getTargetTable());
		
		// 6. 가장 최근 완료 묶음보다 먼저 시작한 묶음의 업무 테이블 행을 삭제하고 교체됨으로 표시한다.
		Long replacedBy = latestComplete.sourceIds.get(0);
		int replacedCount = 0;
		
		for (ChainInfo chain : chains.values()) {
			if (!chain.startedAt.isBefore(latestComplete.startedAt)) {
				continue;
			}
			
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

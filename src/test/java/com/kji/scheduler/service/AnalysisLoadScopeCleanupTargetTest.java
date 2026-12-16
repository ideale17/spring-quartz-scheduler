package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.kji.scheduler.dto.AnalysisLoadScopeTargetDto;
import com.kji.scheduler.mapper.AnalysisLoadMapper;
import com.kji.scheduler.mapper.AnalysisModelMapper;

/**
 * 범위 정리 대상을 지난번에 본 범위 다음부터 차례대로 조회하는지 확인한다.
 */
class AnalysisLoadScopeCleanupTargetTest {

	private final AnalysisLoadMapper mapper = mock(AnalysisLoadMapper.class);
	private final AnalysisLoadScopeService service = new AnalysisLoadScopeService(
			mapper, mock(AnalysisModelMapper.class), mock(AnalysisTargetTablePolicy.class));

	@Test
	void continuesAfterLastScopeAndStartsOverAtTheEnd() {
		AnalysisLoadScopeTargetDto a = target(1L, "a");
		AnalysisLoadScopeTargetDto b = target(1L, "b");
		AnalysisLoadScopeTargetDto c = target(1L, "c");

		when(mapper.findScopeCleanupTargets(null, null, 2)).thenReturn(List.of(a, b));
		when(mapper.findScopeCleanupTargets(1L, "b", 2)).thenReturn(List.of(c));
		when(mapper.findScopeCleanupTargets(1L, "c", 2)).thenReturn(List.of());

		// 처음에는 앞에서부터 조회한다.
		assertThat(service.findCleanupTargets(2)).containsExactly(a, b);
		// 다음에는 지난번 마지막 범위(b) 다음부터 조회한다.
		assertThat(service.findCleanupTargets(2)).containsExactly(c);
		// 끝까지 조회해서 더 없으면 처음부터 다시 조회한다.
		assertThat(service.findCleanupTargets(2)).containsExactly(a, b);

		InOrder order = inOrder(mapper);
		order.verify(mapper).findScopeCleanupTargets(null, null, 2);
		order.verify(mapper).findScopeCleanupTargets(1L, "b", 2);
		order.verify(mapper).findScopeCleanupTargets(1L, "c", 2);
		order.verify(mapper).findScopeCleanupTargets(null, null, 2);
	}

	@Test
	void returnsEmptyWhenNoScopeNeedsCleanup() {
		when(mapper.findScopeCleanupTargets(null, null, 100)).thenReturn(List.of());

		assertThat(service.findCleanupTargets(100)).isEmpty();
		assertThat(service.findCleanupTargets(100)).isEmpty();
	}

	private static AnalysisLoadScopeTargetDto target(Long modelId, String scopeHash) {
		AnalysisLoadScopeTargetDto target = new AnalysisLoadScopeTargetDto();
		target.setAnalysisModelId(modelId);
		target.setScopeHash(scopeHash);
		return target;
	}
}

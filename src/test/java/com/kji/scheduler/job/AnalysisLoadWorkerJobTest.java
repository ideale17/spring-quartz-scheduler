package com.kji.scheduler.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.Scheduler;
import org.quartz.SchedulerContext;

import com.kji.scheduler.dto.AnalysisLoadScopeTargetDto;
import com.kji.scheduler.service.AnalysisLoadScopeService;
import com.kji.scheduler.service.AnalysisLoadWorkerService;
import com.kji.scheduler.service.AutoTaskRegistrationWorkerService;

class AnalysisLoadWorkerJobTest {

	private final AnalysisLoadWorkerService worker = mock(AnalysisLoadWorkerService.class);
	private final AutoTaskRegistrationWorkerService registrationWorker = mock(AutoTaskRegistrationWorkerService.class);
	private final AnalysisLoadScopeService scopeService = mock(AnalysisLoadScopeService.class);
	private final AnalysisLoadWorkerJob job = new AnalysisLoadWorkerJob(worker, registrationWorker, scopeService);
	private final JobExecutionContext context = mock(JobExecutionContext.class);
	private final JobDataMap parameters = new JobDataMap();

	@BeforeEach
	void setUp() throws Exception {
		Scheduler scheduler = mock(Scheduler.class);
		when(context.getScheduler()).thenReturn(scheduler);
		when(scheduler.getContext()).thenReturn(new SchedulerContext());
		when(context.getMergedJobDataMap()).thenReturn(parameters);
	}

	@Test
	void processesLoadRegistrationRequestsBeforeExecutingLoads() throws Exception {
		job.execute(context);

		InOrder order = inOrder(registrationWorker, worker);
		order.verify(registrationWorker).registerPendingLoadTasks(100);
		order.verify(worker).processBatch(100);
	}

	@ParameterizedTest
	@ValueSource(ints = {1, 30, 100})
	void usesBatchSizeFromJobDataMap(int batchSize) throws Exception {
		parameters.put("BATCH_SIZE", String.valueOf(batchSize));

		job.execute(context);

		InOrder order = inOrder(registrationWorker, worker, scopeService);
		order.verify(registrationWorker).registerPendingLoadTasks(batchSize);
		order.verify(worker).processBatch(batchSize);
		order.verify(scopeService).findCleanupTargets(batchSize);
	}

	@Test
	void supportsAnIntegerBatchSize() throws Exception {
		parameters.put("BATCH_SIZE", 25);

		job.execute(context);

		verify(worker).processBatch(25);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"", "0", "-1", "101", "1.5", "abc"})
	void rejectsInvalidBatchSizeBeforeProcessing(String batchSize) {
		parameters.put("BATCH_SIZE", batchSize);

		JobExecutionException exception = assertThrows(JobExecutionException.class, () -> job.execute(context));

		assertEquals("BATCH_SIZE는 1~100 사이의 정수여야 합니다.", exception.getMessage());
		verifyNoInteractions(worker, registrationWorker, scopeService);
	}

	@Test
	void stillExecutesRegisteredLoadsWhenLookingUpRequestsFails() throws Exception {
		when(registrationWorker.registerPendingLoadTasks(100)).thenThrow(new IllegalStateException("조회 실패"));

		job.execute(context);

		verify(worker).processBatch(100);
	}

	@Test
	void cleansUpReplacedScopesAfterExecutingLoads() throws Exception {
		AnalysisLoadScopeTargetDto first = target(1L, "hash-1");
		AnalysisLoadScopeTargetDto second = target(1L, "hash-2");
		when(scopeService.findCleanupTargets(100)).thenReturn(List.of(first, second));
		when(scopeService.cleanupScope(1L, first.getScopeHash())).thenThrow(new IllegalStateException("정리 실패"));

		job.execute(context);

		InOrder order = inOrder(worker, scopeService);
		order.verify(worker).processBatch(100);
		order.verify(scopeService).findCleanupTargets(100);
		verify(scopeService).cleanupScope(1L, second.getScopeHash());
	}

	@Test
	void skipsScopeCleanupWhenLoadBatchFails() throws Exception {
		when(worker.processBatch(100)).thenThrow(new IllegalStateException("적재 실패"));

		try {
			job.execute(context);
		} catch (Exception ignored) {
			// 적재 실패는 Quartz로 전달된다.
		}

		verify(scopeService, never()).findCleanupTargets(100);
	}

	private AnalysisLoadScopeTargetDto target(Long modelId, String scopeHash) {
		AnalysisLoadScopeTargetDto target = new AnalysisLoadScopeTargetDto();
		target.setAnalysisModelId(modelId);
		target.setScopeHash(scopeHash);
		return target;
	}
}

package com.kji.scheduler.job;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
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

	@BeforeEach
	void setUp() throws Exception {
		Scheduler scheduler = mock(Scheduler.class);
		when(context.getScheduler()).thenReturn(scheduler);
		when(scheduler.getContext()).thenReturn(new SchedulerContext());
		when(context.getMergedJobDataMap()).thenReturn(new JobDataMap());
	}

	@Test
	void processesLoadRegistrationRequestsBeforeExecutingLoads() throws Exception {
		job.execute(context);

		InOrder order = inOrder(registrationWorker, worker);
		order.verify(registrationWorker).registerPendingLoadTasks(100);
		order.verify(worker).processBatch(100);
	}

	@Test
	void stillExecutesRegisteredLoadsWhenLookingUpRequestsFails() throws Exception {
		when(registrationWorker.registerPendingLoadTasks(100)).thenThrow(new IllegalStateException("조회 실패"));

		job.execute(context);

		verify(worker).processBatch(100);
	}

	@Test
	void cleansUpReplacedScopesAfterExecutingLoads() throws Exception {
		AnalysisLoadScopeTargetDto first = target(1L, "DEAL_YMD=202401|LAWD_CD=11110");
		AnalysisLoadScopeTargetDto second = target(1L, "DEAL_YMD=202401|LAWD_CD=11140");
		when(scopeService.findCleanupTargets(100)).thenReturn(List.of(first, second));
		when(scopeService.cleanupScope(1L, first.getScopeKey())).thenThrow(new IllegalStateException("정리 실패"));

		job.execute(context);

		InOrder order = inOrder(worker, scopeService);
		order.verify(worker).processBatch(100);
		order.verify(scopeService).findCleanupTargets(100);
		verify(scopeService).cleanupScope(1L, second.getScopeKey());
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

	private AnalysisLoadScopeTargetDto target(Long modelId, String scopeKey) {
		AnalysisLoadScopeTargetDto target = new AnalysisLoadScopeTargetDto();
		target.setAnalysisModelId(modelId);
		target.setScopeKey(scopeKey);
		return target;
	}
}

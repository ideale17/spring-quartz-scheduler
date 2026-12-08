package com.kji.scheduler.job;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.Scheduler;
import org.quartz.SchedulerContext;

import com.kji.scheduler.service.AnalysisLoadWorkerService;
import com.kji.scheduler.service.AutoTaskRegistrationWorkerService;

class AnalysisLoadWorkerJobTest {

	private final AnalysisLoadWorkerService worker = mock(AnalysisLoadWorkerService.class);
	private final AutoTaskRegistrationWorkerService registrationWorker = mock(AutoTaskRegistrationWorkerService.class);
	private final AnalysisLoadWorkerJob job = new AnalysisLoadWorkerJob(worker, registrationWorker);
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
}

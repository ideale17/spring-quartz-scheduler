package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.kji.scheduler.dto.AutoTaskRegistrationDto;
import com.kji.scheduler.mapper.AnalysisLoadMapper;
import com.kji.scheduler.mapper.AutoTaskRegistrationMapper;

class AutoAnalysisLoadRegistrationServiceTest {

	private final AnalysisLoadMapper loadMapper = mock(AnalysisLoadMapper.class);
	private final AutoTaskRegistrationMapper registrationMapper = mock(AutoTaskRegistrationMapper.class);
	private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
	private final AutoTaskRegistrationDto registration = new AutoTaskRegistrationDto();
	private AutoTaskRegistrationWorkerService worker;

	@BeforeEach
	void setUp() {
		when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());

		TransactionInterceptor interceptor = new TransactionInterceptor();
		interceptor.setTransactionManager(manager);
		interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());

		ProxyFactory proxyFactory = new ProxyFactory(new AutoAnalysisLoadRegistrationService(loadMapper, registrationMapper));
		proxyFactory.setProxyTargetClass(true);
		proxyFactory.addAdvice(interceptor);

		AutoAnalysisLoadRegistrationService loadRegistrationService = (AutoAnalysisLoadRegistrationService) proxyFactory.getProxy();
		worker = new AutoTaskRegistrationWorkerService(registrationMapper, mock(AutoTransformTaskRegistrationService.class),
				loadRegistrationService);

		registration.setRegistrationId(1L);
		registration.setRegistrationType("LOAD");
		registration.setTransformResultId(5L);
		registration.setAnalysisModelVersionId(6L);
		registration.setAttemptCount(0);
		when(registrationMapper.lockPendingAutoTaskRegistration(eq(1L), any())).thenReturn(registration);
		when(registrationMapper.findPendingAutoTaskRegistrationIds(eq("LOAD"), any(), eq(50))).thenReturn(List.of(1L));
	}

	@Test
	void registersLoadAndMarksCompletionBeforeCommit() {
		when(loadMapper.insertAutoLoadSource(5L, 6L)).thenReturn(1);
		when(loadMapper.findAutoLoadSourceId(5L, 6L)).thenReturn(12L);
		when(registrationMapper.updateAutoTaskRegistrationComplete(registration, false)).thenReturn(1);

		assertThat(worker.registerPendingLoadTasks(50)).isEqualTo(1);

		assertThat(registration.getAnalysisLoadSourceId()).isEqualTo(12L);
		InOrder order = inOrder(registrationMapper, loadMapper, manager);
		order.verify(registrationMapper).lockPendingAutoTaskRegistration(eq(1L), any());
		order.verify(loadMapper).insertAutoLoadSource(5L, 6L);
		order.verify(registrationMapper).updateAutoTaskRegistrationComplete(registration, false);
		order.verify(loadMapper).updateAutoLoadRegistration(5L, 6L, "REGISTERED", null);
		order.verify(manager).commit(any());
	}

	@Test
	void recordsAnExistingLoadForTheSameModelVersionAndRawData() {
		when(loadMapper.findAutoLoadSourceId(5L, 6L)).thenReturn(12L);
		when(registrationMapper.updateAutoTaskRegistrationComplete(registration, true)).thenReturn(1);

		assertThat(worker.registerPendingLoadTasks(50)).isZero();

		assertThat(registration.getAnalysisLoadSourceId()).isEqualTo(12L);
		verify(loadMapper).updateAutoLoadRegistration(5L, 6L, "ALREADY_REGISTERED", null);
		verify(manager, never()).rollback(any());
	}

	@Test
	void rollsBackFailedRegistrationBeforeRecordingTerminalFailure() {
		registration.setAttemptCount(2);
		when(loadMapper.insertAutoLoadSource(5L, 6L)).thenThrow(new IllegalStateException("test failure"));
		when(registrationMapper.updateAutoTaskRegistrationFailure(any())).thenReturn(1);

		assertThat(worker.registerPendingLoadTasks(50)).isZero();

		InOrder order = inOrder(loadMapper, manager, registrationMapper);
		order.verify(loadMapper).insertAutoLoadSource(5L, 6L);
		order.verify(manager).rollback(any());
		order.verify(registrationMapper).updateAutoTaskRegistrationFailure(any());
		order.verify(loadMapper).updateAutoLoadRegistration(5L, 6L, "FAILED", "자동 적재 작업 등록에 실패했습니다.");
		order.verify(manager).commit(any());
	}
}

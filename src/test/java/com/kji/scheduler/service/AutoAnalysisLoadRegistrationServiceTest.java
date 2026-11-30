package com.kji.scheduler.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.kji.scheduler.dto.TransformTaskDto;
import com.kji.scheduler.mapper.AnalysisLoadMapper;

class AutoAnalysisLoadRegistrationServiceTest {

	private final AnalysisLoadMapper mapper = mock(AnalysisLoadMapper.class);
	private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
	private AutoAnalysisLoadRegistrationService service;

	@BeforeEach
	void setUp() {
		when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());

		TransactionInterceptor interceptor = new TransactionInterceptor();
		interceptor.setTransactionManager(manager);
		interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());

		ProxyFactory proxyFactory = new ProxyFactory(new AnalysisLoadStateService(mapper));
		proxyFactory.setProxyTargetClass(true);
		proxyFactory.addAdvice(interceptor);

		service = new AutoAnalysisLoadRegistrationService((AnalysisLoadStateService) proxyFactory.getProxy());

		var task = new TransformTaskDto();
		task.setAnalysisModelVersionId(6L);
		task.setRawDataId(12L);
		when(mapper.lockPendingAutoLoadTask(1L)).thenReturn(task);
		when(mapper.findPendingAutoLoadTaskIds(50)).thenReturn(List.of(1L));
	}

	@Test
	void registersLoadAndMarksCompletionBeforeCommit() {
		when(mapper.insertAutoLoadSource(1L)).thenReturn(1);
		when(mapper.updateAutoLoadRegistration(1L, "REGISTERED", null)).thenReturn(1);

		service.registerPendingLoads(50);

		var order = inOrder(mapper, manager);
		order.verify(mapper).lockPendingAutoLoadTask(1L);
		order.verify(mapper).insertAutoLoadSource(1L);
		order.verify(mapper).updateAutoLoadRegistration(1L, "REGISTERED", null);
		order.verify(manager).commit(any());
	}

	@Test
	void recordsExistingLoadForSameModelVersionAndRawData() {
		when(mapper.existsLoadSource(6L, 12L)).thenReturn(true);
		when(mapper.updateAutoLoadRegistration(1L, "ALREADY_REGISTERED", null)).thenReturn(1);

		service.registerPendingLoads(50);

		verify(mapper).updateAutoLoadRegistration(1L, "ALREADY_REGISTERED", null);
		verify(manager, never()).rollback(any());
	}

	@Test
	void rollsBackFailedRegistrationBeforeRecordingFailure() {
		when(mapper.insertAutoLoadSource(1L)).thenThrow(new IllegalStateException("test failure"));

		service.registerPendingLoads(50);

		var order = inOrder(mapper, manager);
		order.verify(mapper).insertAutoLoadSource(1L);
		order.verify(manager).rollback(any());
		order.verify(mapper).updateAutoLoadRegistration(1L, "FAILED", "자동 적재 작업 등록에 실패했습니다.");
		order.verify(manager).commit(any());
	}
}

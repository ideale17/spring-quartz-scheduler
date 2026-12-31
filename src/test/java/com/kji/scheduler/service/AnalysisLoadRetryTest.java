package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.kji.scheduler.dto.AnalysisLoadRetryDto;
import com.kji.scheduler.mapper.AnalysisLoadMapper;
import com.kji.scheduler.mapper.AnalysisModelMapper;

@ExtendWith(MockitoExtension.class)
class AnalysisLoadRetryTest {

	private static final Long LOAD_ID = 1L;
	private static final Long RAW_DATA_ID = 10L;
	private static final Long MODEL_ID = 5L;
	private static final Long MODEL_V1_ID = 51L;
	private static final Long MODEL_V2_ID = 52L;
	private static final Long RULE_V1_ID = 101L;
	private static final Long RULE_V2_ID = 102L;
	private static final Long RESULT_ID = 1000L;

	@Mock
	private AnalysisLoadMapper mapper;
	@Mock
	private AnalysisModelMapper modelMapper;
	@InjectMocks
	private AnalysisLoadService service;

	private AnalysisLoadRetryDto source;

	@BeforeEach
	void setUp() {
		source = new AnalysisLoadRetryDto();
		source.setAnalysisLoadSourceId(LOAD_ID);
		source.setStatus("FAILED");
		source.setRawDataId(RAW_DATA_ID);
		source.setTransformResultId(RESULT_ID);
		source.setAnalysisModelId(MODEL_ID);
		source.setModelName("전월세 모델");
		source.setModelEnabled("Y");
		source.setAnalysisModelVersionId(MODEL_V1_ID);
		source.setTransformRuleVersionId(RULE_V1_ID);
		source.setTransformRuleVersionNo(1);
		source.setCurrentModelVersionId(MODEL_V1_ID);
		source.setCurrentModelVersionNo(1);
		source.setCurrentTransformRuleVersionId(RULE_V1_ID);
		source.setCurrentTransformRuleVersionNo(1);

		lenient().when(mapper.lockRawDataForRetry(LOAD_ID)).thenReturn(RAW_DATA_ID);
		lenient().when(mapper.lockRawDataForRetry(99L)).thenReturn(null);
		lenient().when(mapper.findRetryLoadSource(LOAD_ID)).thenReturn(source);
		lenient().when(mapper.resetFailedLoad(LOAD_ID)).thenReturn(1);
		lenient().when(mapper.insertAnalysisLoadSource(MODEL_V2_ID, RULE_V1_ID, RESULT_ID)).thenReturn(1);
	}

	@Test
	void resetsFailedLoadWhenModelVersionIsUnchanged() {
		service.retryAnalysisLoad(LOAD_ID);

		// 잠근 뒤에 상태와 중복을 확인해야 동시 요청을 막을 수 있다.
		InOrder order = inOrder(mapper);
		order.verify(mapper).lockRawDataForRetry(LOAD_ID);
		order.verify(mapper).findRetryLoadSource(LOAD_ID);
		order.verify(mapper).countReloadedSources(LOAD_ID, MODEL_ID, RAW_DATA_ID, MODEL_V1_ID);
		order.verify(mapper).resetFailedLoad(LOAD_ID);
		verify(mapper, never()).insertAnalysisLoadSource(any(), any(), any());
	}

	@Test
	void registersNewLoadWhenOnlyModelVersionChanged() {
		source.setCurrentModelVersionId(MODEL_V2_ID);
		source.setCurrentModelVersionNo(2);

		service.retryAnalysisLoad(LOAD_ID);

		verify(mapper).insertAnalysisLoadSource(MODEL_V2_ID, RULE_V1_ID, RESULT_ID);
		verify(mapper, never()).resetFailedLoad(any());
	}

	@Test
	void rejectsWhenModelUsesAnotherRuleVersion() {
		source.setCurrentModelVersionId(MODEL_V2_ID);
		source.setCurrentTransformRuleVersionId(RULE_V2_ID);
		source.setCurrentTransformRuleVersionNo(2);

		assertThatThrownBy(() -> service.retryAnalysisLoad(LOAD_ID))
				.isInstanceOf(IllegalStateException.class)
				.hasMessage("가공 결과는 규칙 v1인데 적재 모델은 규칙 v2를 사용해 재적재할 수 없습니다.\n"
						+ "가공 대상 관리에서 다시 가공한 뒤 적재 대상 관리에서 등록하세요.");
		verifyNothingRegistered();
	}

	@Test
	void rejectsDisabledModelAndAlreadyReloadedRawData() {
		source.setModelEnabled("N");
		assertThatThrownBy(() -> service.retryAnalysisLoad(LOAD_ID))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("사용 중지 상태");

		source.setModelEnabled("Y");
		when(mapper.countReloadedSources(LOAD_ID, MODEL_ID, RAW_DATA_ID, MODEL_V1_ID)).thenReturn(1L);
		assertThatThrownBy(() -> service.retryAnalysisLoad(LOAD_ID))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("이미 다시 적재한 건");
		verifyNothingRegistered();
	}

	@Test
	void rejectsLoadThatIsMissingOrNotFailed() {
		assertThatThrownBy(() -> service.retryAnalysisLoad(99L)).isInstanceOf(IllegalArgumentException.class);

		source.setStatus("SUCCESS");
		assertThatThrownBy(() -> service.retryAnalysisLoad(LOAD_ID))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("실패한 적재 작업만");
		verifyNothingRegistered();
	}

	private void verifyNothingRegistered() {
		verify(mapper, never()).resetFailedLoad(any());
		verify(mapper, never()).insertAnalysisLoadSource(any(), any(), any());
	}
}

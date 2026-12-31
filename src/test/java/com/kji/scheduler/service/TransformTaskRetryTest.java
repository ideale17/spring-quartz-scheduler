package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.kji.scheduler.dto.TransformAutoConfigDto;
import com.kji.scheduler.dto.TransformRuleDto;
import com.kji.scheduler.dto.TransformRuleRequestDto;
import com.kji.scheduler.dto.TransformRuleVersionDto;
import com.kji.scheduler.dto.TransformTaskDto;
import com.kji.scheduler.mapper.TransformAutoConfigMapper;
import com.kji.scheduler.mapper.TransformRuleMapper;
import com.kji.scheduler.mapper.TransformTaskMapper;

@ExtendWith(MockitoExtension.class)
class TransformTaskRetryTest {

	private static final Long TASK_ID = 1L;
	private static final Long RAW_DATA_ID = 10L;
	private static final Long API_ID = 5L;
	private static final Long RULE_ID = 11L;
	private static final Long V1_ID = 101L;
	private static final Long V2_ID = 102L;

	@Mock
	private TransformTaskMapper mapper;
	@Mock
	private RawDataService rawDataService;
	@Mock
	private TransformRuleService transformRuleService;
	@Mock
	private TransformRuleMapper transformRuleMapper;
	@Mock
	private TransformAutoConfigMapper transformAutoConfigMapper;
	@InjectMocks
	private TransformTaskService service;

	private TransformTaskDto failedTask;
	private TransformRuleDto rule;

	@BeforeEach
	void setUp() {
		failedTask = new TransformTaskDto();
		failedTask.setTransformTaskId(TASK_ID);
		failedTask.setRawDataId(RAW_DATA_ID);
		failedTask.setTransformRuleVersionId(V1_ID);
		failedTask.setStatus("FAILED");

		rule = new TransformRuleDto();
		rule.setEnabled("Y");
		TransformRuleRequestDto ruleDetail = new TransformRuleRequestDto();
		ruleDetail.setRule(rule);
		ruleDetail.setVersion(version(V2_ID, 2));

		lenient().when(mapper.findTransformTask(TASK_ID)).thenReturn(failedTask);
		lenient().when(mapper.lockRawDataForRetry(RAW_DATA_ID)).thenReturn(API_ID);
		lenient().when(transformRuleMapper.findTransformRuleVersion(V1_ID)).thenReturn(version(V1_ID, 1));
		lenient().when(transformRuleService.getTransformRuleDetail(RULE_ID)).thenReturn(ruleDetail);
		lenient().when(transformAutoConfigMapper.findEnabledAutoLoadModelVersionId(RAW_DATA_ID, V2_ID)).thenReturn(null);
		lenient().when(mapper.insertTransformTask(any())).thenAnswer(invocation -> {
			invocation.<TransformTaskDto>getArgument(0).setTransformTaskId(2L);
			return 1;
		});
	}

	@Test
	void registersCurrentRuleVersionWithLoadModelAfterLockingRawData() {
		when(transformAutoConfigMapper.findEnabledAutoLoadModelVersionId(RAW_DATA_ID, V2_ID)).thenReturn(202L);

		assertThat(service.retryTransformTask(TASK_ID)).isEqualTo(2L);

		TransformTaskDto task = insertedTask();
		assertThat(task.getRawDataId()).isEqualTo(RAW_DATA_ID);
		assertThat(task.getTransformRuleVersionId()).isEqualTo(V2_ID);
		assertThat(task.getAnalysisModelVersionId()).isEqualTo(202L);
		assertThat(task.getRequestType()).isEqualTo("MANUAL");
		assertThat(task.getStatus()).isEqualTo("PENDING");

		// 잠근 뒤에 중복을 확인해야 동시 요청을 막을 수 있다.
		InOrder order = inOrder(mapper);
		order.verify(mapper).lockRawDataForRetry(RAW_DATA_ID);
		order.verify(mapper).countDuplicateTransformTask(RAW_DATA_ID, V2_ID);
		order.verify(mapper).insertTransformTask(any());
	}

	@Test
	void rejectsWhenLoadModelUsesAnotherRuleVersion() {
		when(transformAutoConfigMapper.findTransformAutoConfigList(API_ID)).thenReturn(List.of(config("Y", 7L, "Y")));

		assertThatThrownBy(() -> service.retryTransformTask(TASK_ID))
				.isInstanceOf(IllegalStateException.class)
				.hasMessage("가공 규칙은 v2인데 적재 모델은 v1이라 재가공할 수 없습니다.\n"
						+ "적재 모델(전월세 모델)을 v2로 변경한 뒤 다시 시도하세요.");
		verify(mapper, never()).insertTransformTask(any());
	}

	@Test
	void registersTransformOnlyWhenNoEnabledLoadModelIsLinked() {
		// 적재 모델 없음, 적재 모델 사용 중지, 자동 가공 설정 사용 중지는 막지 않는다.
		when(transformAutoConfigMapper.findTransformAutoConfigList(API_ID)).thenReturn(
				List.of(config("Y", null, null), config("Y", 7L, "N"), config("N", 7L, "Y")));

		service.retryTransformTask(TASK_ID);

		assertThat(insertedTask().getAnalysisModelVersionId()).isNull();
	}

	@Test
	void rejectsAlreadyReprocessedRawData() {
		when(mapper.countDuplicateTransformTask(RAW_DATA_ID, V2_ID)).thenReturn(1L);

		assertThatThrownBy(() -> service.retryTransformTask(TASK_ID))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("이미 재가공한 건");
		verify(mapper, never()).insertTransformTask(any());
	}

	@Test
	void rejectsTaskThatIsMissingOrNotFailedAndDisabledRule() {
		assertThatThrownBy(() -> service.retryTransformTask(99L)).isInstanceOf(IllegalArgumentException.class);

		failedTask.setStatus("SUCCESS");
		assertThatThrownBy(() -> service.retryTransformTask(TASK_ID))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("실패한 가공 작업만");

		failedTask.setStatus("FAILED");
		rule.setEnabled("N");
		assertThatThrownBy(() -> service.retryTransformTask(TASK_ID))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("사용 중지된");
		verify(mapper, never()).insertTransformTask(any());
	}

	private TransformTaskDto insertedTask() {
		ArgumentCaptor<TransformTaskDto> captor = ArgumentCaptor.forClass(TransformTaskDto.class);
		verify(mapper).insertTransformTask(captor.capture());
		return captor.getValue();
	}

	private TransformRuleVersionDto version(Long versionId, int versionNo) {
		TransformRuleVersionDto version = new TransformRuleVersionDto();
		version.setTransformRuleVersionId(versionId);
		version.setTransformRuleId(RULE_ID);
		version.setVersionNo(versionNo);
		return version;
	}

	private TransformAutoConfigDto config(String enabled, Long modelId, String modelEnabled) {
		TransformAutoConfigDto config = new TransformAutoConfigDto();
		config.setTransformRuleId(RULE_ID);
		config.setEnabled(enabled);
		config.setAnalysisModelId(modelId);
		config.setAnalysisModelName("전월세 모델");
		config.setAnalysisModelEnabled(modelEnabled);
		config.setAnalysisModelTransformRuleVersionNo(1);
		return config;
	}
}

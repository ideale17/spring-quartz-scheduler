package com.kji.scheduler.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.kji.scheduler.crypto.AesGcmEncryptionService;
import com.kji.scheduler.dto.ExternalApiDto;
import com.kji.scheduler.dto.ExternalApiRequestDto;
import com.kji.scheduler.dto.TransformAutoConfigDto;
import com.kji.scheduler.dto.TransformAutoConfigRequestDto;
import com.kji.scheduler.mapper.ExternalApiMapper;
import com.kji.scheduler.mapper.TransformAutoConfigMapper;

class ExternalApiServiceAutoConfigTest {

	private final ExternalApiMapper mapper = mock(ExternalApiMapper.class);
	private final TransformAutoConfigService transformAutoConfigService = mock(TransformAutoConfigService.class);
	private ExternalApiService service;

	@BeforeEach
	void setUp() {
		service = spy(new ExternalApiService(
				mapper, mock(TransformAutoConfigMapper.class), mock(DynamicJobService.class),
				transformAutoConfigService, mock(AesGcmEncryptionService.class), 3000));
		doNothing().when(service).validateExternalApiUrl(any());

		// 등록 시 생성된 식별자를 설정한다.
		when(mapper.insertExternalApi(any())).thenAnswer(invocation -> {
			ExternalApiDto api = invocation.getArgument(0);
			api.setExternalApiId(10L);
			return 1;
		});
	}

	@Test
	void createSavesAutoConfigsWithCreatedExternalApiId() {
		TransformAutoConfigDto config = autoConfig(3L, 7L);
		ExternalApiRequestDto request = request(List.of(config));

		Long externalApiId = service.createExternalApi(request);

		ArgumentCaptor<TransformAutoConfigRequestDto> captor = ArgumentCaptor.forClass(TransformAutoConfigRequestDto.class);
		verify(transformAutoConfigService).updateTransformAutoConfigs(eq(10L), captor.capture());
		assertEquals(10L, externalApiId);
		assertEquals(List.of(config), captor.getValue().getConfigs());
	}

	@Test
	void createSkipsAutoConfigsWhenEmpty() {
		service.createExternalApi(request(List.of()));

		verifyNoInteractions(transformAutoConfigService);
	}

	@Test
	void createSkipsAutoConfigsWhenNull() {
		service.createExternalApi(request(null));

		verifyNoInteractions(transformAutoConfigService);
	}

	@Test
	void createPropagatesAutoConfigValidationFailure() {
		doThrow(new IllegalArgumentException("가공 규칙을 찾을 수 없습니다. transformRuleId: 3"))
				.when(transformAutoConfigService).updateTransformAutoConfigs(eq(10L), any());

		IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
				() -> service.createExternalApi(request(List.of(autoConfig(3L, null)))));

		assertEquals("가공 규칙을 찾을 수 없습니다. transformRuleId: 3", exception.getMessage());
	}

	private ExternalApiRequestDto request(List<TransformAutoConfigDto> autoConfigs) {
		ExternalApiDto api = new ExternalApiDto();
		api.setApiName("아파트 매매 실거래 - 서울");
		api.setApiUrl("https://example.test/trade");
		api.setHttpMethod("GET");

		ExternalApiRequestDto request = new ExternalApiRequestDto();
		request.setExternalApi(api);
		request.setAutoConfigs(autoConfigs);
		return request;
	}

	private TransformAutoConfigDto autoConfig(Long transformRuleId, Long analysisModelId) {
		TransformAutoConfigDto config = new TransformAutoConfigDto();
		config.setTransformRuleId(transformRuleId);
		config.setEnabled("Y");
		config.setAnalysisModelId(analysisModelId);
		return config;
	}
}

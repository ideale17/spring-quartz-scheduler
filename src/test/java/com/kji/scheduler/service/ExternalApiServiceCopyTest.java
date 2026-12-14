package com.kji.scheduler.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.kji.scheduler.crypto.AesGcmEncryptionService;
import com.kji.scheduler.dto.ExternalApiDto;
import com.kji.scheduler.dto.ExternalApiRequestDto;
import com.kji.scheduler.mapper.ExternalApiMapper;
import com.kji.scheduler.mapper.TransformAutoConfigMapper;

class ExternalApiServiceCopyTest {

	private final ExternalApiMapper mapper = mock(ExternalApiMapper.class);
	private final AesGcmEncryptionService encryptionService = mock(AesGcmEncryptionService.class);
	private ExternalApiService service;

	@BeforeEach
	void setUp() {
		service = spy(new ExternalApiService(
				mapper, mock(TransformAutoConfigMapper.class), mock(DynamicJobService.class),
				mock(TransformAutoConfigService.class), encryptionService, 3000));
		doNothing().when(service).validateExternalApiUrl(any());

		// 암호화·복호화 결과를 구분할 수 있게 설정한다.
		when(encryptionService.encrypt(anyString())).thenAnswer(invocation -> "enc:" + invocation.getArgument(0));
		when(encryptionService.decrypt(anyString())).thenAnswer(invocation -> ((String) invocation.getArgument(0)).replace("enc:", ""));

		when(mapper.insertExternalApi(any())).thenAnswer(invocation -> {
			ExternalApiDto api = invocation.getArgument(0);
			api.setExternalApiId(20L);
			return 1;
		});
	}

	@Test
	void copyUsesSourceApiKeyWhenBlank() {
		when(mapper.findExternalApi(1L)).thenReturn(source("API_KEY", "enc:source-key", null));

		service.createExternalApi(request(apiKey(""), 1L));

		assertEquals("enc:source-key", insertedApi().getAuthValue());
	}

	@Test
	void copyKeepsEnteredApiKey() {
		when(mapper.findExternalApi(1L)).thenReturn(source("API_KEY", "enc:source-key", null));

		service.createExternalApi(request(apiKey("new-key"), 1L));

		assertEquals("enc:new-key", insertedApi().getAuthValue());
	}

	@Test
	void copyUsesSourceBasicPasswordWhenBlank() {
		when(mapper.findExternalApi(1L)).thenReturn(source("BASIC", null, "enc:source-password"));
		ExternalApiDto api = baseApi();
		api.setAuthType("BASIC");
		api.setAuthUsername("user");

		service.createExternalApi(request(api, 1L));

		assertEquals("enc:source-password", insertedApi().getAuthPassword());
	}

	@Test
	void copyDoesNotUseSourceSecretWhenAuthTypeDiffers() {
		when(mapper.findExternalApi(1L)).thenReturn(source("API_KEY", "enc:source-key", null));
		ExternalApiDto api = baseApi();
		api.setAuthType("BEARER");

		IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
				() -> service.createExternalApi(request(api, 1L)));

		assertEquals("Bearer Token 인증은 Token 값이 필수입니다.", exception.getMessage());
		verify(mapper, never()).insertExternalApi(any());
	}

	@Test
	void copyRejectsMissingSource() {
		IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
				() -> service.createExternalApi(request(apiKey(""), 99L)));

		assertEquals("존재하지 않는 External API입니다. externalApiId: 99", exception.getMessage());
		verify(mapper, never()).insertExternalApi(any());
	}

	@Test
	void createWithoutCopySourceStillRequiresApiKey() {
		IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
				() -> service.createExternalApi(request(apiKey(""), null)));

		assertEquals("API Key 인증은 Key 값이 필수입니다.", exception.getMessage());
		verify(mapper, never()).findExternalApi(any());
	}

	private ExternalApiDto insertedApi() {
		ArgumentCaptor<ExternalApiDto> captor = ArgumentCaptor.forClass(ExternalApiDto.class);
		verify(mapper).insertExternalApi(captor.capture());
		return captor.getValue();
	}

	private ExternalApiRequestDto request(ExternalApiDto api, Long copySourceExternalApiId) {
		ExternalApiRequestDto request = new ExternalApiRequestDto();
		request.setExternalApi(api);
		request.setCopySourceExternalApiId(copySourceExternalApiId);
		return request;
	}

	private ExternalApiDto source(String authType, String authValue, String authPassword) {
		ExternalApiDto source = new ExternalApiDto();
		source.setExternalApiId(1L);
		source.setAuthType(authType);
		source.setAuthValue(authValue);
		source.setAuthPassword(authPassword);
		return source;
	}

	private ExternalApiDto apiKey(String authValue) {
		ExternalApiDto api = baseApi();
		api.setAuthType("API_KEY");
		api.setAuthLocation("QUERY");
		api.setAuthKey("serviceKey");
		api.setAuthValue(authValue);
		return api;
	}

	private ExternalApiDto baseApi() {
		ExternalApiDto api = new ExternalApiDto();
		api.setApiName("아파트 매매 실거래 - 경기_copy");
		api.setApiUrl("https://example.test/trade");
		api.setHttpMethod("GET");
		return api;
	}
}

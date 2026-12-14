package com.kji.scheduler.dto;

import java.util.ArrayList;
import java.util.List;

import lombok.Data;

/**
 * External API 등록 요청에 필요한 정보를 담는다.
 */
@Data
public class ExternalApiRequestDto {
	
	private ExternalApiDto externalApi;
	private List<ExternalApiParamDto> params = new ArrayList<>();
	private ExternalApiPagingDto paging;
	private List<TransformAutoConfigDto> autoConfigs = new ArrayList<>();
	
	// 복사 등록 시 원본 External API 식별자. 비밀값을 비워 두면 원본 값을 사용한다.
	private Long copySourceExternalApiId;
	
}

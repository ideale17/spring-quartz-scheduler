package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 가공 규칙에 연결된 External API 정보를 담는다.
 */
@Data
public class LinkedExternalApiDto {
	
	private Long externalApiId;
	private String apiName;
	
}

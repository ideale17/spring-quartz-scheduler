package com.kji.scheduler.dto;

import lombok.Data;

/**
 * External API 실행별 호출 시도 이력의 검색조건과 페이징 정보를 담는다.
 */
@Data
public class ExternalApiCallAttemptSearchDto {
	
	private String executionId;
	private boolean failedOnly;
	
	private int page = 1;
	private int size = 50;
	
	public long getOffset() {
		return ((long) page - 1) * size;
	}
	
}

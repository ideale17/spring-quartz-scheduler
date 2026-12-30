package com.kji.scheduler.dto;

import java.util.List;

import lombok.Data;

/**
 * External API 실행별 호출 시도 이력과 페이징 정보를 담는다.
 */
@Data
public class ExternalApiCallAttemptPageDto {
	
	private List<ExternalApiCallHistoryDto> content;
	
	// 실패만 조회해도 두 건수는 실행 전체를 기준으로 한다.
	private long totalCount;
	private long failedCount;
	
	private int page;
	private int size;
	
}

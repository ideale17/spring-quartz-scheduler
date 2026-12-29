package com.kji.scheduler.dto;

import lombok.Data;

/**
 * External API 실행의 진행 상태를 담는다.
 */
@Data
public class ExternalApiExecutionStatusDto {
	
	private String executionId;
	
	// 실행 상태(RUNNING, SUCCESS, FAILED)
	private String status;
	
	private String errorMessage;
	
	// 현재까지 시작한 요청 수. 재시도는 세지 않는다.
	private Long requestCount;
	
	// 마지막으로 요청한 파라미터 조합 순번. 요청 전이면 null
	private Integer combinationNo;
	
}

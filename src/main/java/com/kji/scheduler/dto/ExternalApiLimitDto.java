package com.kji.scheduler.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * External API 등록·수정 화면에서 사용하는 실행 한도를 담는다.
 */
@Data
@AllArgsConstructor
public class ExternalApiLimitDto {
	
	/** 실행 1회에서 허용하는 최대 요청 수. 반복값 개수와 반복 조합 수도 이 값을 넘을 수 없다. */
	private int maxTotalRequestCount;
}

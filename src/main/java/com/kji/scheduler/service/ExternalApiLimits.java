package com.kji.scheduler.service;

/**
 * External API 실행 한도를 한 곳에서 정의한다.
 * 화면(scheduler-ui src/utils/externalApiLimits.js)의 값과 같게 유지한다.
 */
final class ExternalApiLimits {
	
	/**
	 * 실행 1회에서 허용하는 최대 요청 수.
	 * 모든 조합의 페이지 요청을 합산하며, 반복값 개수와 반복 조합 수도 이 값을 넘을 수 없다.
	 */
	static final int MAX_TOTAL_REQUEST_COUNT = 3000;
	
	private ExternalApiLimits() {
	}
}

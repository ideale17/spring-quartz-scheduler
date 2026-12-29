package com.kji.scheduler.service;

/**
 * External API 실행 중 직접 판단한 오류를 나타낸다.
 * 메시지를 실행 이력과 화면에 그대로 표시하므로 요청 값, 응답 원문, 인증정보를 넣지 않는다.
 */
public class ExternalApiProcessException extends IllegalStateException {
	
	private static final long serialVersionUID = 1L;
	
	public ExternalApiProcessException(String message) {
		super(message);
	}
	
	public ExternalApiProcessException(String message, Throwable cause) {
		super(message, cause);
	}
	
}

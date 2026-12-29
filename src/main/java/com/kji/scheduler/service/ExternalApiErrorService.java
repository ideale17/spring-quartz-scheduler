package com.kji.scheduler.service;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * External API 오류의 원인을 분류하여 실행 이력에 저장할 메시지를 생성한다.
 * 예외 메시지와 응답 원문에는 인증정보가 포함될 수 있으므로 저장하지 않는다.
 */
@Service
public class ExternalApiErrorService {
	
	private static final int MAX_CAUSE_DEPTH = 20;
	
	// 응답에서 읽은 오류 코드는 짧은 영문, 숫자 형식만 저장한다.
	private static final Pattern ERROR_CODE = Pattern.compile("[A-Za-z0-9_-]{1,10}");
	private static final Pattern NORMAL_CODE = Pattern.compile("(?i)(INFO-)?0+");
	
	// 공공데이터포털 오류 메시지별 설명. 오류 코드 20은 여러 메시지에 사용되므로 메시지로 구분한다.
	// https://www.data.go.kr/tcs/dss/selectErrCodePopupView.do
	private static final Map<String, String> PUBLIC_DATA_ERRORS = Map.ofEntries(
			Map.entry("APPLICATION_ERROR", "제공 기관 내부 오류"),
			Map.entry("HTTP_ERROR", "제공 기관 HTTP 오류"),
			Map.entry("SERVICETIMEOUT_ERROR", "제공 기관 응답 시간 초과"),
			Map.entry("INVALID_REQUEST_PARAMETER_ERROR", "잘못된 요청 파라미터"),
			Map.entry("NO_OPENAPI_SERVICE_ERROR", "없거나 폐기된 서비스"),
			Map.entry("SERVICE_KEY_IS_NULL", "인증키 누락"),
			Map.entry("PERMISSION_DENIED", "접근 권한 없음"),
			Map.entry("SERVICE_ACCESS_DENIED_ERROR", "서비스 이용 권한 없음"),
			Map.entry("LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR", "일일 호출 허용량 초과"),
			Map.entry("LIMITED_NUMBER_OF_SERVICE_REQUESTS_PER_SECOND_EXCEEDS_ERROR", "초당 호출 허용량 초과"),
			Map.entry("BLACKLIST_IP_ACCESS_ERROR", "차단된 IP"),
			Map.entry("SERVICE_KEY_IS_NOT_REGISTERED_ERROR", "등록되지 않은 인증키"),
			Map.entry("DEADLINE_HAS_EXPIRED_ERROR", "인증키 사용 기한 만료")
	);
	
	private static final Pattern RETURN_REASON_CODE = createFieldPattern("returnReasonCode");
	private static final Pattern RETURN_AUTH_MESSAGE = createFieldPattern("returnAuthMsg");
	private static final Pattern RESULT_CODE = createFieldPattern("resultCode");
	private static final Pattern RESULT_MESSAGE = createFieldPattern("resultMsg");
	
	/**
	 * 오류 원인을 분류하여 저장용 메시지를 생성한다.
	 *
	 * @param e External API 실행 중 발생한 예외
	 * @return 예외 원문을 포함하지 않는 저장용 오류 메시지
	 */
	public String buildErrorMessage(Exception e) {
		
		// 1. 직접 판단한 오류는 작성한 메시지를 그대로 사용한다.
		if (e instanceof ExternalApiProcessException) {
			return e.getMessage();
		}
		
		// 2. HTTP 오류 응답은 상태코드와 응답의 오류 코드를 사용한다.
		if (e instanceof RestClientResponseException responseException) {
			return buildHttpErrorMessage(responseException);
		}
		
		// 3. 통신 오류는 원인 예외로 구분한다. DB 연결 오류 등을 통신 오류로 표시하지 않도록 호출 예외만 확인한다.
		if (e instanceof RestClientException) {
			String errorMessage = buildCommunicationErrorMessage(e);
			
			if (errorMessage != null) {
				return errorMessage;
			}
		}
		
		// 4. 분류하지 못한 오류는 가장 안쪽 원인의 예외 이름만 사용한다.
		return "외부 API 처리 오류 (" + findRootCause(e).getClass().getSimpleName() + ")";
	}
	
	/**
	 * JSON 또는 XML 응답의 오류 코드로 저장용 메시지를 생성한다.
	 *
	 * @param responseBody External API 응답 본문
	 * @return 오류 코드 메시지, 오류 코드가 없거나 정상 코드이면 null
	 */
	public String findResponseErrorMessage(String responseBody) {
		
		if (responseBody == null || responseBody.isBlank()) {
			return null;
		}
		
		// 1. 공공데이터포털 공통 오류 항목을 먼저 확인하고, 없으면 제공 기관의 결과 항목을 확인한다.
		String code = findField(RETURN_REASON_CODE, responseBody);
		String message = findField(RETURN_AUTH_MESSAGE, responseBody);
		
		if (code == null) {
			code = findField(RESULT_CODE, responseBody);
			message = findField(RESULT_MESSAGE, responseBody);
		}
		
		// 2. 형식에 맞지 않는 코드와 정상 코드는 제외한다.
		if (code == null || !ERROR_CODE.matcher(code).matches() || NORMAL_CODE.matcher(code).matches()) {
			return null;
		}
		
		// 3. 알려진 공공데이터 오류이면 설명을 붙이고, 아니면 응답 메시지 없이 코드만 사용한다.
		String errorName = normalizeErrorName(message);
		String description = PUBLIC_DATA_ERRORS.get(errorName);
		
		if (description == null) {
			return "외부 API 오류 코드 " + code;
		}
		
		return "공공데이터 오류 " + code + ": " + description + " (" + errorName + ")";
	}
	
	/**
	 * HTTP 오류 응답의 저장용 메시지를 생성한다.
	 *
	 * @param e External API HTTP 오류 응답 예외
	 * @return HTTP 상태코드와 응답의 오류 코드를 포함한 저장용 오류 메시지
	 */
	private String buildHttpErrorMessage(RestClientResponseException e) {
		
		int statusCode = e.getStatusCode().value();
		
		// 1. HTTP 상태에 대응하는 메시지를 생성한다.
		String description = switch (statusCode) {
			case 400 -> "외부 API 요청 정보 오류";
			case 401 -> "외부 API 인증 실패";
			case 403 -> "외부 API 접근 권한 없음";
			case 404 -> "외부 API 요청 대상 없음";
			case 408 -> "외부 API 요청 시간 초과";
			case 429 -> "외부 API 호출 한도 초과";
			case 502 -> "외부 API 게이트웨이 오류";
			case 503 -> "외부 API 서비스 사용 불가";
			case 504 -> "외부 API 응답 시간 초과";
			default -> {
				if (e.getStatusCode().is4xxClientError()) {
					yield "외부 API 요청 오류";
				}
				
				if (e.getStatusCode().is5xxServerError()) {
					yield "외부 API 서버 오류";
				}
				
				yield "외부 API 호출 실패";
			}
		};
		
		String errorMessage = description + " (HTTP " + statusCode + ")";
		
		// 2. 응답에 오류 코드가 있으면 함께 표시한다.
		String responseErrorMessage = findResponseErrorMessage(e.getResponseBodyAsString());
		
		return responseErrorMessage == null ? errorMessage : errorMessage + ", " + responseErrorMessage;
	}
	
	/**
	 * 원인 예외를 순서대로 확인하여 통신 오류의 저장용 메시지를 생성한다.
	 *
	 * @param e External API 호출 예외
	 * @return 통신 오류 메시지, 통신 오류가 아니면 null
	 */
	private String buildCommunicationErrorMessage(Exception e) {
		
		Throwable cause = e.getCause();
		IOException otherException = null;
		
		for (int depth = 0; cause != null && depth < MAX_CAUSE_DEPTH; depth++) {
			
			String description = null;
			
			if (cause instanceof SocketTimeoutException) {
				description = buildTimeoutDescription(e, cause);
			} else if (cause instanceof UnknownHostException) {
				description = "서버 주소를 찾을 수 없음";
			} else if (cause instanceof ConnectException || cause instanceof NoRouteToHostException) {
				description = "연결 실패";
			} else if (cause instanceof SSLException) {
				description = "보안 연결 실패";
			} else if (cause instanceof SocketException) {
				description = "통신 중 연결 끊김";
			}
			
			if (description != null) {
				return description + " (" + cause.getClass().getSimpleName() + ")";
			}
			
			if (otherException == null && cause instanceof IOException ioException) {
				otherException = ioException;
			}
			
			cause = cause.getCause();
		}
		
		return otherException == null ? null : "통신 오류 (" + otherException.getClass().getSimpleName() + ")";
	}
	
	/**
	 * 시간 초과가 발생한 단계를 구분한다.
	 *
	 * @param e External API 호출 예외
	 * @param timeout 원인 시간 초과 예외
	 * @return 시간 초과 단계 설명
	 */
	private String buildTimeoutDescription(Exception e, Throwable timeout) {
		
		// 1. RestTemplate은 응답이 시작된 뒤 본문을 읽다가 발생한 오류를 ResourceAccessException으로 감싸지 않는다.
		if (!(e instanceof ResourceAccessException)) {
			return "응답 본문 수신 시간 초과";
		}
		
		// 2. 연결 시간 초과는 예외 유형이 같아 JDK 메시지로 구분한다.
		String message = timeout.getMessage();
		
		return message != null && message.toLowerCase(Locale.ROOT).contains("connect timed out")
				? "연결 시간 초과"
				: "응답 대기 시간 초과";
	}
	
	private Throwable findRootCause(Throwable e) {
		
		Throwable rootCause = e;
		
		for (int depth = 0; rootCause.getCause() != null && depth < MAX_CAUSE_DEPTH; depth++) {
			rootCause = rootCause.getCause();
		}
		
		return rootCause;
	}
	
	/**
	 * XML 태그 또는 JSON 항목의 값을 찾는 정규식을 생성한다.
	 */
	private static Pattern createFieldPattern(String fieldName) {
		return Pattern.compile(
				"<" + fieldName + ">\\s*(?:<!\\[CDATA\\[)?([^<\\]]*)"
						+ "|\"" + fieldName + "\"\\s*:\\s*\"?([^\",}\\]]*)"
		);
	}
	
	private String findField(Pattern pattern, String responseBody) {
		
		Matcher matcher = pattern.matcher(responseBody);
		
		if (!matcher.find()) {
			return null;
		}
		
		String value = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
		value = value.trim();
		
		return value.isEmpty() ? null : value;
	}
	
	// 제공 기관에 따라 'SERVICE KEY IS NOT REGISTERED ERROR.'처럼 공백과 마침표를 사용하므로 형식을 맞춘다.
	private String normalizeErrorName(String message) {
		
		if (message == null) {
			return "";
		}
		
		return message.toUpperCase(Locale.ROOT).replaceAll("\\.+$", "").trim().replaceAll("\\s+", "_");
	}
	
}

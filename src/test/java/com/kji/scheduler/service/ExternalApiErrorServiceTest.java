package com.kji.scheduler.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import javax.net.ssl.SSLHandshakeException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

class ExternalApiErrorServiceTest {

	private static final String SECRET = "test-secret-key";

	private final ExternalApiErrorService errorService = new ExternalApiErrorService();

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void timeoutStageIsClassifiedFromRealHttpCall(boolean responseStarted) throws Exception {

		// 1. 응답을 보내지 않거나, 본문을 일부만 보내고 멈추는 서버를 준비한다.
		try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {

			CompletableFuture<Socket> connection = CompletableFuture.supplyAsync(() -> {
				try {
					Socket socket = server.accept();

					if (responseStarted) {
						socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: application/xml\r\nContent-Length: 1000\r\n\r\n<response>"
								.getBytes(StandardCharsets.UTF_8));
						socket.getOutputStream().flush();
					}

					return socket;
				} catch (IOException e) {
					throw new IllegalStateException(e);
				}
			});

			SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
			requestFactory.setReadTimeout(300);
			RestTemplate restTemplate = new RestTemplate(requestFactory);
			String url = "http://127.0.0.1:" + server.getLocalPort() + "/?serviceKey=" + SECRET;

			// 2. 멈춘 단계에 따라 메시지를 구분해야 한다.
			RestClientException exception = assertThrows(RestClientException.class, () -> restTemplate.getForEntity(url, String.class));

			assertEquals(responseStarted
					? "응답 본문 수신 시간 초과 (SocketTimeoutException)"
					: "응답 대기 시간 초과 (SocketTimeoutException)", errorService.buildErrorMessage(exception));

			connection.get().close();
		}
	}

	@ParameterizedTest
	@MethodSource("communicationErrors")
	void communicationErrorIsClassifiedByCause(IOException cause, String expected) {
		assertEquals(expected, errorService.buildErrorMessage(new ResourceAccessException("I/O error " + SECRET, cause)));
	}

	private static Stream<Arguments> communicationErrors() {
		return Stream.of(
				Arguments.of(new SocketTimeoutException("Connect timed out"), "연결 시간 초과 (SocketTimeoutException)"),
				Arguments.of(new ConnectException(SECRET), "연결 실패 (ConnectException)"),
				Arguments.of(new UnknownHostException(SECRET), "서버 주소를 찾을 수 없음 (UnknownHostException)"),
				Arguments.of(new SSLHandshakeException(SECRET), "보안 연결 실패 (SSLHandshakeException)"),
				Arguments.of(new SocketException(SECRET), "통신 중 연결 끊김 (SocketException)"),
				Arguments.of(new IOException(SECRET, new ConnectException(SECRET)), "연결 실패 (ConnectException)"),
				Arguments.of(new IOException(SECRET), "통신 오류 (IOException)")
		);
	}

	@Test
	void unclassifiedErrorUsesOnlyRootCauseName() {

		// DB 연결 오류처럼 외부 호출이 아닌 오류를 통신 오류로 표시하지 않아야 한다.
		RuntimeException exception = new RuntimeException(SECRET, new RuntimeException(SECRET, new ConnectException(SECRET)));

		assertEquals("외부 API 처리 오류 (ConnectException)", errorService.buildErrorMessage(exception));
		assertEquals("외부 API 처리 오류 (IllegalStateException)", errorService.buildErrorMessage(new IllegalStateException(SECRET)));
	}

	@Test
	void processExceptionUsesItsOwnMessage() {
		assertEquals("사용 중지된 External API입니다.",
				errorService.buildErrorMessage(new ExternalApiProcessException("사용 중지된 External API입니다.")));
	}

	@Test
	void httpErrorIncludesStatusAndKnownErrorCodeWithoutBody() {

		assertEquals("외부 API 호출 한도 초과 (HTTP 429)", errorService.buildErrorMessage(httpError(HttpStatus.TOO_MANY_REQUESTS, SECRET)));
		assertEquals("외부 API 인증 실패 (HTTP 401), 공공데이터 오류 30: 등록되지 않은 인증키 (SERVICE_KEY_IS_NOT_REGISTERED_ERROR)",
				errorService.buildErrorMessage(httpError(HttpStatus.UNAUTHORIZED,
						"<cmmMsgHeader><returnAuthMsg>SERVICE_KEY_IS_NOT_REGISTERED_ERROR</returnAuthMsg><returnReasonCode>30</returnReasonCode></cmmMsgHeader>")));
	}

	private HttpClientErrorException httpError(HttpStatus status, String body) {
		return HttpClientErrorException.create(status, status.getReasonPhrase(), null, body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
	}

	@ParameterizedTest
	@MethodSource("responseErrors")
	void responseErrorCodeIsReadFromXmlAndJson(String body, String expected) {
		assertEquals(expected, errorService.findResponseErrorMessage(body));
	}

	private static Stream<Arguments> responseErrors() {
		return Stream.of(
				Arguments.of("<header><resultCode>22</resultCode><resultMsg>LIMITED NUMBER OF SERVICE REQUESTS EXCEEDS ERROR.</resultMsg></header>",
						"공공데이터 오류 22: 일일 호출 허용량 초과 (LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR)"),
				Arguments.of("{\"header\":{\"resultCode\":\"20\",\"resultMsg\":\"SERVICE_KEY_IS_NULL\"}}",
						"공공데이터 오류 20: 인증키 누락 (SERVICE_KEY_IS_NULL)"),
				Arguments.of("{\"resultCode\" : 99, \"resultMsg\" : \"key " + SECRET + "\"}", "외부 API 오류 코드 99"),
				Arguments.of("<resultCode><![CDATA[31]]></resultCode><resultMsg><![CDATA[DEADLINE_HAS_EXPIRED_ERROR]]></resultMsg>",
						"공공데이터 오류 31: 인증키 사용 기한 만료 (DEADLINE_HAS_EXPIRED_ERROR)")
		);
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "<html>error</html>", "{\"resultCode\":\"00\"}", "<resultCode>000</resultCode>",
			"{\"resultCode\":\"INFO-000\"}", "{\"resultCode\":\"test-secret-key\"}"})
	void missingNormalOrInvalidCodeIsIgnored(String body) {
		assertNull(errorService.findResponseErrorMessage(body));
	}
}

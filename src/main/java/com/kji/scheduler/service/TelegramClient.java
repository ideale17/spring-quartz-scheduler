package com.kji.scheduler.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 텔레그램 Bot API로 지정된 채팅에 메시지를 보낸다.
 * 알림 실패가 호출한 작업을 실패시키지 않도록 예외를 던지지 않고 결과만 반환한다.
 */
@Slf4j
@Service
public class TelegramClient {

	private static final String API_BASE_URL = "https://api.telegram.org/bot";

	// 텔레그램 sendMessage 본문 최대 길이
	static final int MAX_TEXT_LENGTH = 4096;
	private static final String TRUNCATED_SUFFIX = "\n...(이하 생략)";

	// 첫 요청을 포함한 최대 시도 횟수와 재시도 전 대기 시간
	private static final int MAX_ATTEMPTS = 3;
	private static final long[] RETRY_DELAY_MILLIS = {1000L, 2000L};

	// 429 응답의 retry_after가 이보다 길면 기다리지 않고 포기한다.
	private static final long MAX_RETRY_AFTER_MILLIS = 30000L;

	private final ObjectMapper objectMapper;
	private final HttpClient httpClient;
	private final Sleeper sleeper;
	private final boolean enabled;
	private final String botToken;
	private final String chatId;
	private final int readTimeout;

	@Autowired
	public TelegramClient(
			ObjectMapper objectMapper,
			@Value("${app.telegram.enabled:false}") boolean enabled,
			@Value("${app.telegram.bot-token:}") String botToken,
			@Value("${app.telegram.chat-id:}") String chatId,
			@Value("${app.telegram.connect-timeout:3000}") int connectTimeout,
			@Value("${app.telegram.read-timeout:10000}") int readTimeout) {

		this(objectMapper, enabled, botToken, chatId, readTimeout,
				HttpClient.newBuilder()
						.connectTimeout(Duration.ofMillis(connectTimeout))
						.build(),
				Thread::sleep);

		// 설정이 빠진 채 켜져 있으면 알림이 조용히 꺼진 것처럼 보이지 않도록 경고한다.
		if (enabled && !isConfigured()) {
			log.warn("텔레그램 알림이 켜져 있지만 봇 토큰 또는 채팅 ID가 없어 알림을 보내지 않습니다.");
		}
	}

	/**
	 * 테스트에서 HTTP 클라이언트와 대기 처리를 교체할 수 있도록 생성한다.
	 *
	 * @param objectMapper JSON 변환 객체
	 * @param enabled 텔레그램 알림 사용 여부
	 * @param botToken 봇 토큰
	 * @param chatId 메시지를 받을 채팅 ID
	 * @param readTimeout 요청 제한 시간(밀리초)
	 * @param httpClient HTTP 클라이언트
	 * @param sleeper 재시도 전 대기 처리
	 */
	TelegramClient(ObjectMapper objectMapper, boolean enabled, String botToken, String chatId,
			int readTimeout, HttpClient httpClient, Sleeper sleeper) {

		this.objectMapper = objectMapper;
		this.enabled = enabled;
		this.botToken = botToken;
		this.chatId = chatId;
		this.readTimeout = readTimeout;
		this.httpClient = httpClient;
		this.sleeper = sleeper;
	}

	/**
	 * 텔레그램 알림을 보낼 수 있는 설정인지 확인한다.
	 *
	 * @return 사용 여부가 켜져 있고 봇 토큰과 채팅 ID가 모두 있으면 true
	 */
	public boolean isConfigured() {
		return enabled && botToken != null && !botToken.isBlank() && chatId != null && !chatId.isBlank();
	}

	/**
	 * 설정된 채팅에 텍스트 메시지를 보낸다. 연결 오류, 5xx, 429 응답은 최대 3회까지 시도한다.
	 *
	 * @param text 보낼 메시지. 4096자를 넘으면 잘라서 보낸다.
	 * @return 텔레그램이 메시지를 받았으면 true, 설정이 없거나 모든 시도가 실패하면 false
	 */
	public boolean sendMessage(String text) {

		// 1. 설정이 없으면 호출하지 않는다.
		if (!isConfigured()) return false;

		// 2. 요청을 만든다. 토큰이 URL에 들어가므로 URL은 로그에 남기지 않는다.
		HttpRequest request;

		try {
			ObjectNode body = objectMapper.createObjectNode();
			body.put("chat_id", chatId);
			body.put("text", truncate(text));
			body.put("disable_web_page_preview", true);

			request = HttpRequest.newBuilder()
					.uri(URI.create(API_BASE_URL + botToken + "/sendMessage"))
					.timeout(Duration.ofMillis(readTimeout))
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
					.build();
		} catch (Exception e) {
			log.warn("텔레그램 메시지 요청을 만들지 못했습니다. 오류: {}", e.getClass().getSimpleName());
			return false;
		}

		// 3. 재시도할 수 있는 실패는 대기 후 다시 보낸다.
		for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {

			long waitMillis;

			try {
				HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
				int status = response.statusCode();

				if (status >= 200 && status < 300) return true;

				// 3-1. 너무 자주 보낸 경우 텔레그램이 알려 준 시간만큼 기다린다.
				if (status == 429) {
					waitMillis = getRetryAfterMillis(response.body());

					if (waitMillis > MAX_RETRY_AFTER_MILLIS) {
						log.warn("텔레그램 전송 제한 대기 시간이 길어 메시지를 보내지 않습니다. 대기 시간: {}ms", waitMillis);
						return false;
					}

				// 3-2. 텔레그램 서버 오류는 다시 시도한다.
				} else if (status >= 500) {
					waitMillis = RETRY_DELAY_MILLIS[Math.min(attempt - 1, RETRY_DELAY_MILLIS.length - 1)];
					log.warn("텔레그램 메시지 전송 실패. 시도: {}/{}, HTTP 상태: {}", attempt, MAX_ATTEMPTS, status);

				// 3-3. 잘못된 토큰, 채팅 ID 등 요청 오류는 다시 보내도 같으므로 바로 끝낸다.
				} else {
					log.warn("텔레그램 메시지 전송 실패. HTTP 상태: {}, 설명: {}", status, getDescription(response.body()));
					return false;
				}

			} catch (IOException e) {
				// 연결 실패와 시간 초과는 다시 시도한다.
				waitMillis = RETRY_DELAY_MILLIS[Math.min(attempt - 1, RETRY_DELAY_MILLIS.length - 1)];
				log.warn("텔레그램 메시지 전송 실패. 시도: {}/{}, 오류: {}", attempt, MAX_ATTEMPTS, e.getClass().getSimpleName());

			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return false;
			}

			// 4. 마지막 시도가 아니면 기다린 뒤 다시 보낸다.
			if (attempt < MAX_ATTEMPTS) {
				try {
					sleeper.sleep(waitMillis);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return false;
				}
			}
		}

		log.warn("텔레그램 메시지를 {}회 시도했지만 보내지 못해 버립니다.", MAX_ATTEMPTS);
		return false;
	}

	/**
	 * 메시지를 보낸 채팅이 알림을 받도록 설정된 채팅인지 확인한다.
	 *
	 * @param messageChatId 텔레그램 메시지의 chat.id
	 * @return 설정된 채팅 ID와 같으면 true
	 */
	public boolean isAllowedChat(String messageChatId) {
		return chatId != null && !chatId.isBlank() && chatId.trim().equals(messageChatId);
	}
	
	/**
	 * 봇이 받은 새 메시지를 롱 폴링으로 조회한다. 새 메시지가 없으면 최대 timeoutSeconds 동안 기다린다.
	 * 재시도하지 않으며, 호출한 쪽이 실패 시 잠시 쉬었다가 다시 호출한다.
	 *
	 * @param offset 이 값보다 작은 update_id는 확인 처리하고 받지 않는다. 처음 호출할 때는 null
	 * @param timeoutSeconds 새 메시지를 기다릴 최대 시간(초)
	 * @return 텔레그램 응답의 result 배열
	 * @throws IllegalStateException 설정이 없거나 호출 또는 응답 처리에 실패한 경우
	 */
	public JsonNode getUpdates(Long offset, int timeoutSeconds) {
		
		// 1. 설정이 없으면 호출하지 않는다.
		if (!isConfigured()) {
			throw new IllegalStateException("텔레그램 설정이 없어 메시지를 조회할 수 없습니다.");
		}
		
		try {
			
			// 2. 일반 메시지만 받도록 요청한다. 토큰이 URL에 들어가므로 URL은 로그나 예외에 남기지 않는다.
			ObjectNode body = objectMapper.createObjectNode();
			
			if (offset != null) {
				body.put("offset", offset);
			}
			
			body.put("timeout", timeoutSeconds);
			body.putArray("allowed_updates").add("message");
			
			// 3. 롱 폴링 대기 시간보다 요청 제한 시간을 길게 둔다.
			HttpRequest request = HttpRequest.newBuilder()
					.uri(URI.create(API_BASE_URL + botToken + "/getUpdates"))
					.timeout(Duration.ofMillis(timeoutSeconds * 1000L + readTimeout))
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
					.build();
			
			HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
			
			// 4. 실패 응답은 상태와 텔레그램 설명만 담아 알린다.
			if (response.statusCode() < 200 || response.statusCode() >= 300) {
				throw new IllegalStateException("텔레그램 메시지 조회 실패. HTTP 상태: " + response.statusCode()
						+ ", 설명: " + getDescription(response.body()));
			}
			
			JsonNode result = objectMapper.readTree(response.body()).path("result");
			
			if (!result.isArray()) {
				throw new IllegalStateException("텔레그램 메시지 조회 응답 형식이 올바르지 않습니다.");
			}
			
			return result;
			
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("텔레그램 메시지 조회가 중단되었습니다.");
			
		} catch (IOException e) {
			// 원인 예외 메시지에 URL이 들어갈 수 있어 예외 종류만 남긴다.
			throw new IllegalStateException("텔레그램 메시지 조회 중 통신 오류가 발생했습니다. 오류: " + e.getClass().getSimpleName());
		}
	}
	
	/**
	 * 텔레그램 최대 길이를 넘는 메시지를 자른다. 한 글자가 둘로 나뉘지 않도록 자르는 위치를 맞춘다.
	 *
	 * @param text 원본 메시지
	 * @return 최대 길이 이하의 메시지
	 */
	static String truncate(String text) {

		if (text == null) return "";
		if (text.length() <= MAX_TEXT_LENGTH) return text;

		int end = MAX_TEXT_LENGTH - TRUNCATED_SUFFIX.length();

		if (Character.isHighSurrogate(text.charAt(end - 1))) {
			end--;
		}

		return text.substring(0, end) + TRUNCATED_SUFFIX;
	}

	/**
	 * 429 응답 본문의 parameters.retry_after(초)를 밀리초로 바꾼다. 값이 없으면 1초를 기다린다.
	 *
	 * @param body 텔레그램 응답 본문
	 * @return 다시 보내기 전 기다릴 시간(밀리초)
	 */
	private long getRetryAfterMillis(String body) {

		try {
			JsonNode retryAfter = objectMapper.readTree(body).path("parameters").path("retry_after");

			if (retryAfter.canConvertToLong() && retryAfter.asLong() > 0) {
				return retryAfter.asLong() * 1000L;
			}
		} catch (Exception e) {
			// 응답 본문을 읽지 못하면 기본 대기 시간을 사용한다.
		}

		return RETRY_DELAY_MILLIS[0];
	}

	/**
	 * 실패 응답 본문에서 텔레그램이 알려 준 오류 설명을 꺼낸다.
	 *
	 * @param body 텔레그램 응답 본문
	 * @return 오류 설명. 읽지 못하면 빈 문자열
	 */
	private String getDescription(String body) {

		try {
			return objectMapper.readTree(body).path("description").asText("");
		} catch (Exception e) {
			return "";
		}
	}

	/**
	 * 재시도 전 대기 처리. 테스트에서 실제로 기다리지 않도록 교체한다.
	 */
	@FunctionalInterface
	interface Sleeper {
		void sleep(long millis) throws InterruptedException;
	}

}

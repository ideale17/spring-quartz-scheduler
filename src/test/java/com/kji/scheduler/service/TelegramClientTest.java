package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Flow;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class TelegramClientTest {

	private ObjectMapper objectMapper;
	private HttpClient httpClient;
	private List<Long> sleeps;
	private TelegramClient telegramClient;

	@BeforeEach
	void setUp() {
		objectMapper = new ObjectMapper();
		httpClient = mock(HttpClient.class);
		sleeps = new ArrayList<>();
		telegramClient = createClient(true, "test-token", "12345");
	}

	@Test
	void sendsMessageToConfiguredChat() throws Exception {
		mockResponses(response(200, "{\"ok\":true}"));

		assertThat(telegramClient.sendMessage("실패 알림")).isTrue();

		HttpRequest request = captureRequests(1).get(0);
		assertThat(request.uri().toString()).isEqualTo("https://api.telegram.org/bottest-token/sendMessage");
		JsonNode body = objectMapper.readTree(readBody(request));
		assertThat(body.path("chat_id").asText()).isEqualTo("12345");
		assertThat(body.path("text").asText()).isEqualTo("실패 알림");
		assertThat(sleeps).isEmpty();
	}

	@Test
	void doesNotCallTelegramWhenDisabledOrNotConfigured() {
		assertThat(createClient(false, "test-token", "12345").sendMessage("알림")).isFalse();
		assertThat(createClient(true, "", "12345").sendMessage("알림")).isFalse();
		assertThat(createClient(true, "test-token", " ").sendMessage("알림")).isFalse();

		verifyNoInteractions(httpClient);
	}

	@Test
	void retriesConnectionErrorsThreeTimesWithoutThrowing() throws Exception {
		when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
				.thenThrow(new HttpConnectTimeoutException("HTTP connect timed out"));

		assertThat(telegramClient.sendMessage("알림")).isFalse();

		verify(httpClient, times(3)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
		assertThat(sleeps).containsExactly(1000L, 2000L);
	}

	@Test
	void retriesServerErrorUntilSuccess() throws Exception {
		mockResponses(response(502, "Bad Gateway"), response(200, "{\"ok\":true}"));

		assertThat(telegramClient.sendMessage("알림")).isTrue();

		verify(httpClient, times(2)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
		assertThat(sleeps).containsExactly(1000L);
	}

	@Test
	void waitsRetryAfterSecondsWhenRateLimited() throws Exception {
		mockResponses(
				response(429, "{\"ok\":false,\"error_code\":429,\"parameters\":{\"retry_after\":5}}"),
				response(200, "{\"ok\":true}"));

		assertThat(telegramClient.sendMessage("알림")).isTrue();

		assertThat(sleeps).containsExactly(5000L);
	}

	@Test
	void givesUpWhenRetryAfterIsTooLong() throws Exception {
		mockResponses(response(429, "{\"ok\":false,\"parameters\":{\"retry_after\":120}}"));

		assertThat(telegramClient.sendMessage("알림")).isFalse();

		verify(httpClient, times(1)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
		assertThat(sleeps).isEmpty();
	}

	@Test
	void doesNotRetryClientErrors() throws Exception {
		mockResponses(response(400, "{\"ok\":false,\"description\":\"Bad Request: chat not found\"}"));

		assertThat(telegramClient.sendMessage("알림")).isFalse();

		verify(httpClient, times(1)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
		assertThat(sleeps).isEmpty();
	}

	@Test
	void truncatesMessageLongerThanTelegramLimit() throws Exception {
		mockResponses(response(200, "{\"ok\":true}"));

		telegramClient.sendMessage("가".repeat(5000));

		String text = objectMapper.readTree(readBody(captureRequests(1).get(0))).path("text").asText();
		assertThat(text).hasSize(TelegramClient.MAX_TEXT_LENGTH).endsWith("(이하 생략)");
	}

	@Test
	void doesNotSplitSurrogatePairWhenTruncating() {
		String text = "a".repeat(TelegramClient.MAX_TEXT_LENGTH - "\n...(이하 생략)".length() - 1) + "😀" + "b".repeat(100);

		String truncated = TelegramClient.truncate(text);

		assertThat(truncated.length()).isLessThanOrEqualTo(TelegramClient.MAX_TEXT_LENGTH);
		assertThat(Character.isHighSurrogate(truncated.charAt(truncated.indexOf('\n') - 1))).isFalse();
	}

	@Test
	void requestsNewMessagesWithOffsetAndLongPollingTimeout() throws Exception {
		mockResponses(response(200, "{\"ok\":true,\"result\":[{\"update_id\":7}]}"));

		JsonNode updates = telegramClient.getUpdates(7L, 25);

		assertThat(updates).hasSize(1);
		HttpRequest request = captureRequests(1).get(0);
		assertThat(request.uri().toString()).isEqualTo("https://api.telegram.org/bottest-token/getUpdates");
		assertThat(request.timeout()).hasValue(java.time.Duration.ofSeconds(35));
		JsonNode body = objectMapper.readTree(readBody(request));
		assertThat(body.path("offset").asLong()).isEqualTo(7L);
		assertThat(body.path("timeout").asInt()).isEqualTo(25);
		assertThat(body.path("allowed_updates").get(0).asText()).isEqualTo("message");
	}

	@Test
	void omitsOffsetOnFirstRequest() throws Exception {
		mockResponses(response(200, "{\"ok\":true,\"result\":[]}"));

		assertThat(telegramClient.getUpdates(null, 25)).isEmpty();

		assertThat(objectMapper.readTree(readBody(captureRequests(1).get(0))).has("offset")).isFalse();
	}

	@Test
	void reportsConflictWithoutExposingToken() throws Exception {
		mockResponses(response(409,
				"{\"ok\":false,\"description\":\"Conflict: terminated by other getUpdates request\"}"));

		assertThatThrownBy(() -> telegramClient.getUpdates(null, 25))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("409")
				.hasMessageContaining("terminated by other getUpdates request")
				.hasMessageNotContaining("test-token");
	}

	@Test
	void reportsConnectionErrorWithoutExposingToken() throws Exception {
		when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
				.thenThrow(new IOException("https://api.telegram.org/bottest-token/getUpdates"));

		assertThatThrownBy(() -> telegramClient.getUpdates(null, 25))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageNotContaining("test-token");
	}

	@Test
	void allowsOnlyConfiguredChat() {
		assertThat(telegramClient.isAllowedChat("12345")).isTrue();
		assertThat(telegramClient.isAllowedChat("99999")).isFalse();
		assertThat(createClient(true, "test-token", "").isAllowedChat("")).isFalse();
	}

	private TelegramClient createClient(boolean enabled, String botToken, String chatId) {
		return new TelegramClient(objectMapper, enabled, botToken, chatId, 10000, httpClient, sleeps::add);
	}

	@SuppressWarnings("unchecked")
	private HttpResponse<String> response(int status, String body) {
		HttpResponse<String> response = mock(HttpResponse.class);
		when(response.statusCode()).thenReturn(status);
		when(response.body()).thenReturn(body);
		return response;
	}

	@SuppressWarnings("unchecked")
	private void mockResponses(HttpResponse<String> first, HttpResponse<String>... rest) throws IOException, InterruptedException {
		when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(first, rest);
	}

	@SuppressWarnings("unchecked")
	private List<HttpRequest> captureRequests(int count) throws IOException, InterruptedException {
		ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
		verify(httpClient, times(count)).send(captor.capture(), any(HttpResponse.BodyHandler.class));
		return captor.getAllValues();
	}

	private String readBody(HttpRequest request) {
		StringBuilder body = new StringBuilder();
		request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
			@Override
			public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
			@Override
			public void onNext(ByteBuffer item) { body.append(StandardCharsets.UTF_8.decode(item)); }
			@Override
			public void onError(Throwable throwable) { throw new IllegalStateException(throwable); }
			@Override
			public void onComplete() { }
		});
		return body.toString();
	}
}

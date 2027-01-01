package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kji.scheduler.dto.DashboardPipelineSummaryDto;
import com.kji.scheduler.dto.RecentFailureDto;
import com.kji.scheduler.mapper.DashboardMapper;

class TelegramCommandServiceTest {

	// 서버는 UTC, 2026-12-24 08:11 UTC = 한국 시간 12/24 17:11
	private static final Instant NOW = Instant.parse("2026-12-24T08:11:00Z");
	private static final ZoneId SERVER_ZONE = ZoneOffset.UTC;

	private final ObjectMapper objectMapper = new ObjectMapper();
	private TelegramClient telegramClient;
	private DashboardMapper dashboardMapper;
	private MutableClock clock;
	private TelegramCommandService service;

	@BeforeEach
	void setUp() {
		telegramClient = mock(TelegramClient.class);
		dashboardMapper = mock(DashboardMapper.class);
		when(telegramClient.isConfigured()).thenReturn(true);
		when(telegramClient.isAllowedChat("12345")).thenReturn(true);
		clock = new MutableClock(NOW, SERVER_ZONE);
		service = new TelegramCommandService(telegramClient, dashboardMapper, true, clock);
	}

	@Test
	void doesNothingWhenCommandsAreOffOrNotConfigured() {
		new TelegramCommandService(telegramClient, dashboardMapper, false, clock).pollCommands();
		when(telegramClient.isConfigured()).thenReturn(false);
		service.pollCommands();

		verify(telegramClient, never()).getUpdates(any(), anyInt());
	}

	@Test
	void answersStatusWithTodayRangeInKoreanTime() throws Exception {
		DashboardPipelineSummaryDto summary = new DashboardPipelineSummaryDto();
		summary.setApiExecutionCount(3);
		summary.setApiSuccessCount(3);
		when(dashboardMapper.findPipelineSummary(isNull(), any(), any())).thenReturn(summary);
		mockUpdates(update(1, "12345", "/status", NOW));

		service.pollCommands();

		// 한국 시간 12/24 0시 = UTC 12/23 15시
		verify(dashboardMapper).findPipelineSummary(null,
				LocalDateTime.of(2026, 12, 23, 15, 0), LocalDateTime.of(2026, 12, 24, 8, 11));
		assertThat(sentMessage()).startsWith("""
				[Data Pipeline Manager] 오늘 현황 (12/24 17:11 기준)
				수집: 실행 3, 성공 3, 실패 0 (수집 데이터 0건)""");
	}

	@Test
	void answersRecentFailuresNewestFirst() throws Exception {
		RecentFailureDto collect = new RecentFailureDto();
		collect.setStage("COLLECT");
		collect.setFailedAt(LocalDateTime.of(2026, 12, 24, 7, 31));
		collect.setTargetName("아파트매매_서울");
		collect.setErrorMessage("연결 실패");
		RecentFailureDto transform = new RecentFailureDto();
		transform.setStage("TRANSFORM");
		transform.setFailedAt(LocalDateTime.of(2026, 12, 24, 6, 2));
		transform.setErrorMessage("반복 경로에 해당하는\nXML 데이터가 없습니다.");
		when(dashboardMapper.findRecentFailures(10)).thenReturn(List.of(collect, transform));
		mockUpdates(update(1, "12345", "/fail@pomi_scheduler_bot", NOW));

		service.pollCommands();

		assertThat(sentMessage()).isEqualTo("""
				[Data Pipeline Manager] 최근 실패 2건
				12/24 16:31 수집 | 아파트매매_서울 - 연결 실패
				12/24 15:02 가공 | 반복 경로에 해당하는 XML 데이터가 없습니다.""");
	}

	@Test
	void answersNoFailuresAndHelpForUnknownCommand() {
		when(dashboardMapper.findRecentFailures(10)).thenReturn(List.of());

		assertThat(service.buildReply("/fail")).isEqualTo("[Data Pipeline Manager] 최근 실패가 없습니다.");
		assertThat(service.buildReply("/start")).isEqualTo(TelegramCommandService.HELP_MESSAGE);
		assertThat(service.buildReply("안녕")).isEqualTo(TelegramCommandService.HELP_MESSAGE);
	}

	@Test
	void ignoresOtherChatsAndOldMessagesButMovesOffset() throws Exception {
		mockUpdates(
				update(5, "99999", "/status", NOW),
				update(6, "12345", "/status", NOW.minusSeconds(120)));

		service.pollCommands();
		mockUpdates();
		service.pollCommands();

		verify(telegramClient, never()).sendMessage(anyString());
		verifyNoInteractions(dashboardMapper);
		verify(telegramClient).getUpdates(isNull(), eq(25));
		verify(telegramClient).getUpdates(eq(7L), eq(25));
	}

	@Test
	void repliesWithErrorMessageWhenQueryFails() throws Exception {
		when(dashboardMapper.findRecentFailures(10)).thenThrow(new IllegalStateException("DB 연결 실패"));
		mockUpdates(update(1, "12345", "/fail", NOW));

		service.pollCommands();

		assertThat(sentMessage()).contains("조회 중 오류가 발생했습니다");
	}

	@Test
	void pausesThirtySecondsAfterPollingFailure() {
		when(telegramClient.getUpdates(any(), anyInt())).thenThrow(new IllegalStateException("HTTP 상태: 409"));

		service.pollCommands();
		clock.plusSeconds(29);
		service.pollCommands();
		clock.plusSeconds(1);
		service.pollCommands();

		verify(telegramClient, times(2)).getUpdates(any(), anyInt());
	}

	private void mockUpdates(JsonNode... updates) throws Exception {
		JsonNode array = objectMapper.valueToTree(List.of(updates));
		when(telegramClient.getUpdates(any(), anyInt())).thenReturn(array);
	}

	private JsonNode update(long updateId, String chatId, String text, Instant sentAt) throws Exception {
		return objectMapper.readTree("""
				{"update_id": %d, "message": {"chat": {"id": %s}, "date": %d, "text": "%s"}}
				""".formatted(updateId, chatId, sentAt.getEpochSecond(), text));
	}

	private String sentMessage() {
		ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
		verify(telegramClient).sendMessage(message.capture());
		return message.getValue();
	}

	private static class MutableClock extends Clock {

		private Instant instant;
		private final ZoneId zone;

		MutableClock(Instant instant, ZoneId zone) {
			this.instant = instant;
			this.zone = zone;
		}

		void plusSeconds(long seconds) { instant = instant.plusSeconds(seconds); }

		@Override
		public ZoneId getZone() { return zone; }

		@Override
		public Clock withZone(ZoneId zone) { return Clock.fixed(instant, zone); }

		@Override
		public Instant instant() { return instant; }
	}
}

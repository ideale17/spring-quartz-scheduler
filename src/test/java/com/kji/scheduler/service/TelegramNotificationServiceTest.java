package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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

import com.kji.scheduler.dto.DashboardFailureSummaryDto;
import com.kji.scheduler.dto.DashboardPipelineSummaryDto;
import com.kji.scheduler.mapper.DashboardMapper;

class TelegramNotificationServiceTest {

	// 서버는 UTC, 2026-12-23 23:00 UTC = 한국 시간 12/24 08:00
	private static final Instant STARTED_AT = Instant.parse("2026-12-23T23:00:00Z");
	private static final ZoneId SERVER_ZONE = ZoneOffset.UTC;
	private static final long QUIET_PERIOD_MILLIS = 600000L;

	private TelegramClient telegramClient;
	private DashboardMapper dashboardMapper;
	private MutableClock clock;
	private TelegramNotificationService service;

	@BeforeEach
	void setUp() {
		telegramClient = mock(TelegramClient.class);
		dashboardMapper = mock(DashboardMapper.class);
		when(telegramClient.isConfigured()).thenReturn(true);
		clock = new MutableClock(STARTED_AT, SERVER_ZONE);
		service = new TelegramNotificationService(telegramClient, dashboardMapper, true, QUIET_PERIOD_MILLIS, clock);
	}

	@Test
	void doesNothingWhenTelegramIsNotConfigured() {
		when(telegramClient.isConfigured()).thenReturn(false);
		clock.plusSeconds(60);

		service.checkFailures();
		service.sendDailySummary();

		verifyNoInteractions(dashboardMapper);
	}

	@Test
	void skipsOnlyFailureAlertWhenItIsTurnedOff() {
		TelegramNotificationService summaryOnly =
				new TelegramNotificationService(telegramClient, dashboardMapper, false, QUIET_PERIOD_MILLIS, clock);
		when(dashboardMapper.findPipelineSummary(isNull(), any(), any())).thenReturn(new DashboardPipelineSummaryDto());
		clock.plusSeconds(60);

		summaryOnly.checkFailures();
		summaryOnly.sendDailySummary();

		verify(dashboardMapper, never()).findFailureSummary(any(), any());
		verify(telegramClient).sendMessage(anyString());
	}

	@Test
	void checksFromStartupAndContinuesFromLastCheckedTime() {
		LocalDateTime startedAt = LocalDateTime.ofInstant(STARTED_AT, SERVER_ZONE);
		when(dashboardMapper.findFailureSummary(any(), any())).thenReturn(List.of());

		clock.plusSeconds(60);
		service.checkFailures();
		clock.plusSeconds(60);
		service.checkFailures();

		verify(dashboardMapper).findFailureSummary(startedAt, startedAt.plusSeconds(50));
		verify(dashboardMapper).findFailureSummary(startedAt.plusSeconds(50), startedAt.plusSeconds(110));
		verify(telegramClient, never()).sendMessage(anyString());
	}

	@Test
	void retriesSameRangeWhenQueryFails() {
		LocalDateTime startedAt = LocalDateTime.ofInstant(STARTED_AT, SERVER_ZONE);
		when(dashboardMapper.findFailureSummary(any(), any()))
				.thenThrow(new IllegalStateException("DB 연결 실패"))
				.thenReturn(List.of());

		clock.plusSeconds(60);
		service.checkFailures();
		clock.plusSeconds(60);
		service.checkFailures();

		verify(dashboardMapper).findFailureSummary(startedAt, startedAt.plusSeconds(50));
		verify(dashboardMapper).findFailureSummary(startedAt, startedAt.plusSeconds(110));
	}

	@Test
	void sendsOneMessageGroupedByStageInKoreanTime() {
		when(dashboardMapper.findFailureSummary(any(), any())).thenReturn(List.of(
				failure("COLLECT", 1, "HTTP 429 Too Many Requests", "아파트매매_서울"),
				failure("TRANSFORM", 12, "반복 경로에 해당하는\n XML 데이터가 없습니다.", null)));

		clock.plusSeconds(70);
		service.checkFailures();

		ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
		verify(telegramClient).sendMessage(message.capture());
		assertThat(message.getValue()).isEqualTo("""
				[Data Pipeline Manager] 실패 알림 (12/24 08:00 ~ 12/24 08:01)
				수집 실패 1건: 아파트매매_서울 - HTTP 429 Too Many Requests
				가공 실패 12건: 반복 경로에 해당하는 XML 데이터가 없습니다. 외""");
	}

	@Test
	void sendsFirstFailureAtOnceAndBatchesFollowingFailuresForQuietPeriod() {
		LocalDateTime startedAt = LocalDateTime.ofInstant(STARTED_AT, SERVER_ZONE);
		List<DashboardFailureSummaryDto> failures = List.of(failure("TRANSFORM", 3, "가공 오류", null));
		when(dashboardMapper.findFailureSummary(any(), any())).thenReturn(failures, failures, List.of(), failures);

		// 1. 첫 실패는 바로 보낸다.
		clock.plusSeconds(60);
		service.checkFailures();

		// 2. 보낸 뒤 10분 동안은 조회하지 않는다.
		for (int minute = 2; minute <= 10; minute++) {
			clock.plusSeconds(60);
			service.checkFailures();
		}

		// 3. 10분이 지나면 쉬는 동안의 실패를 한 구간으로 묶어 보낸다.
		clock.plusSeconds(60);
		service.checkFailures();

		// 4. 다음 10분 뒤 실패가 없으면 보내지 않고, 그 다음 실패는 바로 보낸다.
		clock.plusSeconds(600);
		service.checkFailures();
		clock.plusSeconds(60);
		service.checkFailures();

		verify(dashboardMapper).findFailureSummary(startedAt, startedAt.plusSeconds(50));
		verify(dashboardMapper).findFailureSummary(startedAt.plusSeconds(50), startedAt.plusSeconds(650));
		verify(dashboardMapper).findFailureSummary(startedAt.plusSeconds(650), startedAt.plusSeconds(1250));
		verify(dashboardMapper).findFailureSummary(startedAt.plusSeconds(1250), startedAt.plusSeconds(1310));
		verify(dashboardMapper, times(4)).findFailureSummary(any(), any());
		verify(telegramClient, times(3)).sendMessage(anyString());
	}

	@Test
	void sendsYesterdaySummaryUsingKoreanDayRange() {
		DashboardPipelineSummaryDto summary = new DashboardPipelineSummaryDto();
		summary.setApiExecutionCount(256);
		summary.setApiSuccessCount(254);
		summary.setApiFailedCount(2);
		summary.setCollectedCount(3120);
		summary.setTransformCreatedCount(3120);
		summary.setTransformSuccessCount(3108);
		summary.setTransformFailedCount(12);
		summary.setLoadCreatedCount(3108);
		summary.setLoadSuccessCount(3108);
		summary.setAutoLoadRegistrationFailedCount(1);
		when(dashboardMapper.findPipelineSummary(isNull(), any(), any())).thenReturn(summary);

		service.sendDailySummary();

		// 한국 시간 12/23 0시~12/24 0시 = UTC 12/22 15시~12/23 15시
		verify(dashboardMapper).findPipelineSummary(null,
				LocalDateTime.of(2026, 12, 22, 15, 0), LocalDateTime.of(2026, 12, 23, 15, 0));
		verify(telegramClient).sendMessage(eq("""
				[Data Pipeline Manager] 12/23 처리 요약
				수집: 실행 256, 성공 254, 실패 2 (수집 데이터 3,120건)
				가공: 등록 3,120, 성공 3,108, 실패 12, 현재 대기 0
				적재: 등록 3,108, 성공 3,108, 실패 0, 현재 대기 0
				자동 적재 등록 실패 1건"""));
	}

	private DashboardFailureSummaryDto failure(String stage, long count, String message, String targetName) {
		DashboardFailureSummaryDto failure = new DashboardFailureSummaryDto();
		failure.setStage(stage);
		failure.setFailedCount(count);
		failure.setLatestErrorMessage(message);
		failure.setLatestTargetName(targetName);
		return failure;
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

package com.kji.scheduler.service;

import java.text.NumberFormat;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.kji.scheduler.dto.DashboardFailureSummaryDto;
import com.kji.scheduler.dto.DashboardPipelineSummaryDto;
import com.kji.scheduler.mapper.DashboardMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * 수집, 가공, 적재 실패를 주기적으로 확인해 텔레그램으로 알리고 매일 전날 처리 요약을 보낸다.
 * Spring 스케줄러 스레드에서 실행되므로 알림 실패가 Quartz 작업에 영향을 주지 않는다.
 */
@Slf4j
@Service
public class TelegramNotificationService {

	// 메시지에 표시하는 시각과 하루 요약 범위의 기준 시간대
	static final ZoneId DISPLAY_ZONE = ZoneId.of("Asia/Seoul");

	// 확인 직전에 끝난 실패가 아직 커밋되지 않았을 수 있어 이 시간만큼 늦게 확인한다.
	static final long CHECK_LAG_SECONDS = 10L;

	private static final int MAX_ERROR_MESSAGE_LENGTH = 200;
	private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("MM/dd HH:mm");
	private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("MM/dd");

	static final Map<String, String> STAGE_NAMES = Map.of(
			"COLLECT", "수집",
			"TRANSFORM", "가공",
			"LOAD", "적재",
			"AUTO_TRANSFORM", "자동 가공 등록",
			"AUTO_LOAD", "자동 적재 등록");

	private final TelegramClient telegramClient;
	private final DashboardMapper dashboardMapper;
	private final Clock clock;
	private final long quietPeriodMillis;
	private final boolean failureAlertEnabled;

	// 다음 실패 확인의 시작 시각(서버 시간대). 서버를 시작한 시각부터 확인한다.
	private LocalDateTime lastCheckedAt;

	// 마지막으로 실패 알림을 보낸 시각(서버 시간대). 이후 쉬는 시간 동안은 확인하지 않는다.
	private LocalDateTime lastSentAt;

	@Autowired
	public TelegramNotificationService(TelegramClient telegramClient, DashboardMapper dashboardMapper,
			@Value("${app.telegram.failure-alert-enabled:true}") boolean failureAlertEnabled,
			@Value("${app.telegram.failure-quiet-period:600000}") long quietPeriodMillis) {
		this(telegramClient, dashboardMapper, failureAlertEnabled, quietPeriodMillis, Clock.systemDefaultZone());
	}

	/**
	 * 테스트에서 현재 시각과 서버 시간대를 고정할 수 있도록 생성한다.
	 *
	 * @param telegramClient 텔레그램 메시지 전송 클라이언트
	 * @param dashboardMapper 실패와 처리 현황 조회 Mapper
	 * @param failureAlertEnabled 실패 알림 사용 여부. 꺼도 하루 요약과 명령 응답은 동작한다.
	 * @param quietPeriodMillis 실패 알림을 보낸 뒤 확인을 쉬는 시간(밀리초)
	 * @param clock 현재 시각과 서버 시간대
	 */
	TelegramNotificationService(TelegramClient telegramClient, DashboardMapper dashboardMapper,
			boolean failureAlertEnabled, long quietPeriodMillis, Clock clock) {
		this.telegramClient = telegramClient;
		this.dashboardMapper = dashboardMapper;
		this.failureAlertEnabled = failureAlertEnabled;
		this.quietPeriodMillis = quietPeriodMillis;
		this.clock = clock;
		this.lastCheckedAt = LocalDateTime.now(clock);
	}

	/**
	 * 지난 확인 이후 실패로 끝난 처리를 단계별로 묶어 한 메시지로 보낸다.
	 * 알림을 보낸 뒤 쉬는 시간 동안은 확인하지 않고, 쉬는 시간이 끝나면 그동안 쌓인 실패를 한 번에 보낸다.
	 * 조회에 실패하면 다음 확인에서 같은 구간부터 다시 조회하고, 전송에 실패한 알림은 다시 보내지 않는다.
	 */
	@Scheduled(
			initialDelayString = "${app.telegram.failure-check-interval:60000}",
			fixedDelayString = "${app.telegram.failure-check-interval:60000}")
	public void checkFailures() {

		// 1. 알림 설정이 없거나 실패 알림을 껐으면 조회하지 않는다.
		if (!failureAlertEnabled || !telegramClient.isConfigured()) return;

		// 2. 최근에 알림을 보냈으면 쉬는 시간이 끝날 때까지 확인하지 않는다. 확인 시작 시각은 그대로 두어 실패가 빠지지 않는다.
		LocalDateTime now = LocalDateTime.now(clock);

		if (lastSentAt != null && now.isBefore(lastSentAt.plus(Duration.ofMillis(quietPeriodMillis)))) return;

		// 3. 지난 확인 시각부터 커밋 지연을 뺀 현재 시각까지를 확인 구간으로 정한다.
		LocalDateTime from = lastCheckedAt;
		LocalDateTime to = now.minusSeconds(CHECK_LAG_SECONDS);

		if (!to.isAfter(from)) return;

		// 4. 구간의 실패를 단계별로 조회한다.
		List<DashboardFailureSummaryDto> failures;

		try {
			failures = dashboardMapper.findFailureSummary(from, to);
		} catch (Exception e) {
			log.warn("텔레그램 실패 알림 대상 조회 실패. 다음 확인에서 다시 조회합니다.", e);
			return;
		}

		// 5. 조회한 구간은 다시 확인하지 않는다.
		lastCheckedAt = to;

		// 6. 실패가 있을 때만 알림을 보내고, 보낸 시각부터 쉬는 시간을 시작한다.
		if (failures == null || failures.isEmpty()) return;

		telegramClient.sendMessage(buildFailureMessage(failures, from, to));
		lastSentAt = now;
	}

	/**
	 * 매일 정해진 시각에 전날(한국 시간 0시~24시) 처리 요약을 보낸다.
	 */
	@Scheduled(cron = "${app.telegram.daily-summary-cron:0 0 8 * * *}", zone = "Asia/Seoul")
	public void sendDailySummary() {

		// 1. 알림 설정이 없으면 조회하지 않는다.
		if (!telegramClient.isConfigured()) return;

		// 2. 한국 시간 기준 전날 범위를 서버 시간대의 시각으로 바꾼다.
		LocalDate today = LocalDate.now(clock.withZone(DISPLAY_ZONE));
		LocalDate summaryDate = today.minusDays(1);
		LocalDateTime start = toServerTime(summaryDate);
		LocalDateTime end = toServerTime(today);

		// 3. 대시보드와 같은 쿼리로 전체 API의 처리 실적을 조회해 보낸다.
		try {
			DashboardPipelineSummaryDto summary = dashboardMapper.findPipelineSummary(null, start, end);
			telegramClient.sendMessage(buildSummaryMessage(
					"[Data Pipeline Manager] " + DATE_FORMAT.format(summaryDate) + " 처리 요약", summary));
		} catch (Exception e) {
			log.warn("텔레그램 하루 요약 조회 실패. summaryDate: {}", summaryDate, e);
		}
	}

	/**
	 * 단계별 실패 건수와 가장 최근 오류를 알림 메시지로 만든다.
	 *
	 * @param failures 단계별 실패 요약
	 * @param from 확인 구간 시작(서버 시간대)
	 * @param to 확인 구간 끝(서버 시간대)
	 * @return 텔레그램으로 보낼 메시지
	 */
	String buildFailureMessage(List<DashboardFailureSummaryDto> failures, LocalDateTime from, LocalDateTime to) {

		StringBuilder message = new StringBuilder()
				.append("[Data Pipeline Manager] 실패 알림 (")
				.append(TIME_FORMAT.format(toDisplayTime(from)))
				.append(" ~ ")
				.append(TIME_FORMAT.format(toDisplayTime(to)))
				.append(")");

		for (DashboardFailureSummaryDto failure : failures) {

			message.append("\n")
					.append(STAGE_NAMES.getOrDefault(failure.getStage(), failure.getStage()))
					.append(" 실패 ")
					.append(formatCount(failure.getFailedCount()))
					.append("건: ");

			if (failure.getLatestTargetName() != null && !failure.getLatestTargetName().isBlank()) {
				message.append(failure.getLatestTargetName()).append(" - ");
			}

			message.append(shorten(failure.getLatestErrorMessage()));

			if (failure.getFailedCount() > 1) {
				message.append(" 외");
			}
		}

		return message.toString();
	}

	/**
	 * 단계별 처리 실적을 요약 메시지로 만든다. 하루 요약과 /status 명령이 같은 문구를 쓴다.
	 * 대기 건수는 보내는 시점의 값이다.
	 *
	 * @param title 메시지 첫 줄
	 * @param summary 단계별 처리 실적
	 * @return 텔레그램으로 보낼 메시지
	 */
	static String buildSummaryMessage(String title, DashboardPipelineSummaryDto summary) {

		StringBuilder message = new StringBuilder()
				.append(title)
				.append("\n수집: 실행 ").append(formatCount(summary.getApiExecutionCount()))
				.append(", 성공 ").append(formatCount(summary.getApiSuccessCount()))
				.append(", 실패 ").append(formatCount(summary.getApiFailedCount()))
				.append(" (수집 데이터 ").append(formatCount(summary.getCollectedCount())).append("건)")
				.append("\n가공: 등록 ").append(formatCount(summary.getTransformCreatedCount()))
				.append(", 성공 ").append(formatCount(summary.getTransformSuccessCount()))
				.append(", 실패 ").append(formatCount(summary.getTransformFailedCount()))
				.append(", 현재 대기 ").append(formatCount(summary.getPendingTransformCount()))
				.append("\n적재: 등록 ").append(formatCount(summary.getLoadCreatedCount()))
				.append(", 성공 ").append(formatCount(summary.getLoadSuccessCount()))
				.append(", 실패 ").append(formatCount(summary.getLoadFailedCount()))
				.append(", 현재 대기 ").append(formatCount(summary.getPendingLoadCount()));

		if (summary.getAutoLoadRegistrationFailedCount() > 0) {
			message.append("\n자동 적재 등록 실패 ")
					.append(formatCount(summary.getAutoLoadRegistrationFailedCount())).append("건");
		}

		return message.toString();
	}

	// 한국 시간 날짜의 0시를 서버 시간대의 시각으로 바꾼다. DB 시각은 서버 시간대로 저장된다.
	private LocalDateTime toServerTime(LocalDate displayDate) {
		return displayDate.atStartOfDay(DISPLAY_ZONE).withZoneSameInstant(clock.getZone()).toLocalDateTime();
	}

	// 서버 시간대의 시각을 메시지에 표시할 한국 시간으로 바꾼다.
	private LocalDateTime toDisplayTime(LocalDateTime serverTime) {
		return serverTime.atZone(clock.getZone()).withZoneSameInstant(DISPLAY_ZONE).toLocalDateTime();
	}

	// 긴 오류 메시지는 한 줄로 줄이고 최대 길이까지만 남긴다.
	private String shorten(String errorMessage) {
		return shorten(errorMessage, MAX_ERROR_MESSAGE_LENGTH);
	}

	/**
	 * 오류 메시지를 한 줄로 줄이고 최대 길이까지만 남긴다.
	 *
	 * @param errorMessage 원본 오류 메시지
	 * @param maxLength 남길 최대 길이
	 * @return 메시지에 표시할 오류 문구
	 */
	static String shorten(String errorMessage, int maxLength) {

		if (errorMessage == null || errorMessage.isBlank()) return "(오류 메시지 없음)";

		String oneLine = errorMessage.replaceAll("\\s+", " ").trim();

		return oneLine.length() <= maxLength ? oneLine : oneLine.substring(0, maxLength) + "...";
	}

	static String formatCount(long count) {
		return NumberFormat.getIntegerInstance(Locale.KOREA).format(count);
	}

}

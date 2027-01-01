package com.kji.scheduler.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.kji.scheduler.dto.DashboardPipelineSummaryDto;
import com.kji.scheduler.dto.RecentFailureDto;
import com.kji.scheduler.mapper.DashboardMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * 텔레그램 봇이 받은 명령(/status, /fail, /help)에 조회 결과로 답한다.
 * 서버에서 텔레그램으로 새 메시지를 묻는 롱 폴링 방식이라 외부에서 들어오는 경로가 필요 없다.
 * 조회 전용이며, 설정된 채팅에서 온 메시지에만 답한다.
 */
@Slf4j
@Service
public class TelegramCommandService {

	// 새 메시지를 기다리는 최대 시간(초)
	static final int LONG_POLLING_TIMEOUT_SECONDS = 25;

	// 조회에 실패하면 이 시간 동안 쉬었다가 다시 조회한다.
	static final long FAILURE_PAUSE_SECONDS = 30L;

	// 이보다 오래된 메시지에는 답하지 않는다. 서버가 꺼져 있는 동안 보낸 명령에 한꺼번에 답하지 않기 위해서다.
	static final long MAX_MESSAGE_AGE_SECONDS = 60L;

	static final int RECENT_FAILURE_LIMIT = 10;
	private static final int MAX_ERROR_MESSAGE_LENGTH = 100;
	private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("MM/dd HH:mm");

	static final String HELP_MESSAGE = """
			[Data Pipeline Manager] 명령 목록
			/status 오늘 수집, 가공, 적재 현황
			/fail 최근 실패 10건
			/help 명령 목록""";

	private final TelegramClient telegramClient;
	private final DashboardMapper dashboardMapper;
	private final boolean commandsEnabled;
	private final Clock clock;

	// 다음 조회에 넘길 오프셋. 텔레그램이 이보다 작은 메시지를 확인 처리하므로 메모리에만 둔다.
	private Long offset;

	// 조회 실패 후 다시 조회할 시각
	private Instant pausedUntil = Instant.MIN;

	@Autowired
	public TelegramCommandService(TelegramClient telegramClient, DashboardMapper dashboardMapper,
			@Value("${app.telegram.commands-enabled:true}") boolean commandsEnabled) {
		this(telegramClient, dashboardMapper, commandsEnabled, Clock.systemDefaultZone());
	}

	/**
	 * 테스트에서 현재 시각과 서버 시간대를 고정할 수 있도록 생성한다.
	 *
	 * @param telegramClient 텔레그램 API 클라이언트
	 * @param dashboardMapper 처리 현황과 실패 조회 Mapper
	 * @param commandsEnabled 명령 응답 사용 여부
	 * @param clock 현재 시각과 서버 시간대
	 */
	TelegramCommandService(TelegramClient telegramClient, DashboardMapper dashboardMapper,
			boolean commandsEnabled, Clock clock) {
		this.telegramClient = telegramClient;
		this.dashboardMapper = dashboardMapper;
		this.commandsEnabled = commandsEnabled;
		this.clock = clock;
	}

	/**
	 * 새 메시지를 롱 폴링으로 받아 명령에 답한다. 한 번 호출에 최대 25초 기다린다.
	 */
	@Scheduled(initialDelay = 5000L, fixedDelay = 1000L)
	public void pollCommands() {

		// 1. 명령 응답을 껐거나 설정이 없으면 조회하지 않는다.
		if (!commandsEnabled || !telegramClient.isConfigured()) return;

		// 2. 직전 조회가 실패했으면 쉬는 시간이 끝날 때까지 기다린다.
		if (clock.instant().isBefore(pausedUntil)) return;

		// 3. 새 메시지를 조회한다. 실패하면 로그를 한 번 남기고 잠시 쉰다.
		JsonNode updates;

		try {
			updates = telegramClient.getUpdates(offset, LONG_POLLING_TIMEOUT_SECONDS);
		} catch (Exception e) {
			log.warn("텔레그램 명령 조회 실패. {}초 후 다시 조회합니다. 원인: {}", FAILURE_PAUSE_SECONDS, e.getMessage());
			pausedUntil = clock.instant().plusSeconds(FAILURE_PAUSE_SECONDS);
			return;
		}

		// 4. 메시지마다 오프셋을 먼저 올려, 처리 중 오류가 나도 같은 메시지를 다시 받지 않게 한다.
		for (JsonNode update : updates) {

			offset = update.path("update_id").asLong() + 1;

			try {
				handleUpdate(update);
			} catch (Exception e) {
				log.warn("텔레그램 명령 처리 실패. update_id: {}", update.path("update_id").asLong(), e);
			}
		}
	}

	/**
	 * 허용된 채팅에서 최근에 보낸 명령이면 답한다.
	 *
	 * @param update 텔레그램 update 객체
	 */
	private void handleUpdate(JsonNode update) {

		JsonNode message = update.path("message");

		// 1. 텍스트 메시지가 아니면 무시한다.
		if (!message.path("text").isTextual()) return;

		// 2. 설정된 채팅이 아니면 답하지 않는다.
		String chatId = message.path("chat").path("id").asText();

		if (!telegramClient.isAllowedChat(chatId)) {
			log.info("허용되지 않은 채팅의 텔레그램 메시지를 무시합니다.");
			return;
		}

		// 3. 오래된 메시지에는 답하지 않는다.
		long sentAt = message.path("date").asLong();

		if (sentAt < clock.instant().getEpochSecond() - MAX_MESSAGE_AGE_SECONDS) return;

		// 4. 명령에 맞는 답을 보낸다.
		telegramClient.sendMessage(buildReply(message.path("text").asText()));
	}

	/**
	 * 받은 명령에 보낼 답을 만든다. 모르는 명령에는 명령 목록을 보낸다.
	 *
	 * @param text 받은 메시지
	 * @return 보낼 답
	 */
	String buildReply(String text) {

		// 그룹 채팅에서는 /status@봇이름 형태로 올 수 있어 봇 이름을 뗀다.
		String command = text.trim().split("\\s+")[0].toLowerCase(Locale.ROOT);
		int botNameIndex = command.indexOf('@');

		if (botNameIndex > 0) {
			command = command.substring(0, botNameIndex);
		}

		try {
			return switch (command) {
				case "/status" -> buildStatusMessage();
				case "/fail" -> buildFailMessage();
				default -> HELP_MESSAGE;
			};
		} catch (Exception e) {
			log.warn("텔레그램 명령 조회 실패. command: {}", command, e);
			return "[Data Pipeline Manager] 조회 중 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.";
		}
	}

	/**
	 * 오늘(한국 시간 0시부터 지금까지) 처리 현황을 하루 요약과 같은 문구로 만든다.
	 *
	 * @return /status 답
	 */
	private String buildStatusMessage() {

		// 1. 한국 시간 오늘 0시와 지금을 서버 시간대의 시각으로 바꾼다.
		LocalDateTime now = LocalDateTime.now(clock);
		LocalDate today = LocalDate.now(clock.withZone(TelegramNotificationService.DISPLAY_ZONE));
		LocalDateTime start = today.atStartOfDay(TelegramNotificationService.DISPLAY_ZONE)
				.withZoneSameInstant(clock.getZone()).toLocalDateTime();

		// 2. 대시보드와 같은 쿼리로 전체 API의 처리 현황을 조회한다.
		DashboardPipelineSummaryDto summary = dashboardMapper.findPipelineSummary(null, start, now);

		return TelegramNotificationService.buildSummaryMessage(
				"[Data Pipeline Manager] 오늘 현황 (" + TIME_FORMAT.format(toDisplayTime(now)) + " 기준)", summary);
	}

	/**
	 * 최근 실패를 최신순으로 한 줄씩 나열한다.
	 *
	 * @return /fail 답
	 */
	private String buildFailMessage() {

		List<RecentFailureDto> failures = dashboardMapper.findRecentFailures(RECENT_FAILURE_LIMIT);

		if (failures.isEmpty()) return "[Data Pipeline Manager] 최근 실패가 없습니다.";

		StringBuilder message = new StringBuilder()
				.append("[Data Pipeline Manager] 최근 실패 ").append(failures.size()).append("건");

		for (RecentFailureDto failure : failures) {

			message.append("\n")
					.append(failure.getFailedAt() == null ? "--/-- --:--" : TIME_FORMAT.format(toDisplayTime(failure.getFailedAt())))
					.append(" ")
					.append(TelegramNotificationService.STAGE_NAMES.getOrDefault(failure.getStage(), failure.getStage()))
					.append(" | ");

			if (failure.getTargetName() != null && !failure.getTargetName().isBlank()) {
				message.append(failure.getTargetName()).append(" - ");
			}

			message.append(TelegramNotificationService.shorten(failure.getErrorMessage(), MAX_ERROR_MESSAGE_LENGTH));
		}

		return message.toString();
	}

	// 서버 시간대의 시각을 메시지에 표시할 한국 시간으로 바꾼다.
	private LocalDateTime toDisplayTime(LocalDateTime serverTime) {
		return serverTime.atZone(clock.getZone())
				.withZoneSameInstant(TelegramNotificationService.DISPLAY_ZONE).toLocalDateTime();
	}

}

# 텔레그램 알림과 명령 응답 설계

## 1. 개요

수집, 가공, 적재 실패를 텔레그램으로 알리고, 매일 전날 처리 요약을 보내고, 정해진 명령에 조회 결과로 답한다.

- 실패 알림: 1분마다 새로 실패한 처리를 단계별로 묶어 한 메시지로 보낸다. 보낸 뒤 10분 동안은 쉬고, 그동안의 실패는 한 번에 보낸다.
- 하루 요약: 매일 08:00(Asia/Seoul)에 전날 0시~24시 처리 실적을 보낸다.
- 명령 응답: `/status`, `/fail`, `/help`에 답한다.
- 스케줄러 백엔드가 텔레그램 Bot API를 직접 호출한다. 다른 에이전트나 봇 서버를 거치지 않는다.
- 조회 전용이다. 텔레그램에서 Job을 실행하거나 데이터를 바꾸는 기능은 없다.

## 2. 주요 구성 요소

- `TelegramClient`: `sendMessage`, `getUpdates` 호출, 타임아웃과 재시도
- `TelegramNotificationService`: 실패 확인과 하루 요약 스케줄, 메시지 문구
- `TelegramCommandService`: 명령 수신(롱 폴링)과 응답
- `DashboardMapper.findFailureSummary`: 구간별 단계별 실패 건수와 가장 최근 오류
- `DashboardMapper.findPipelineSummary`: 대시보드와 같은 처리 실적 집계(하루 요약, `/status`에 사용)
- `DashboardMapper.findRecentFailures`: 단계를 합친 최근 실패 목록(`/fail`에 사용)

## 3. 실패를 DB에서 확인하는 이유

가공과 적재 Worker는 작업을 건별로 처리하고, 한 건이 실패해도 해당 작업 상태만 `FAILED`로 바꾼 뒤 Quartz Job은 성공으로 끝난다.
그래서 `JobLogListener`(Job 단위 이력)로는 수집 실패만 알 수 있다.

알림은 다음 테이블의 `FAILED` 행을 종료 시각 기준으로 조회한다.

| 단계 | 테이블 | 구간 기준 컬럼 |
|---|---|---|
| 수집 | `SCHED_EXTERNAL_API_EXEC_LOG` | `FINISHED_AT` |
| 가공 | `SCHED_TRANSFORM_TASK` | `FINISHED_AT` |
| 적재 | `SCHED_ANALYSIS_LOAD_SOURCE` | `FINISHED_AT` |
| 자동 가공 등록, 자동 적재 등록 | `SCHED_AUTO_TASK_REGISTRATION` | `UPDATED_AT` |

파이프라인 코드는 바꾸지 않으며, 알림은 Spring `@Scheduled` 스레드에서 실행되므로 알림 실패가 Quartz 작업에 영향을 주지 않는다.
Quartz Job으로 만들지 않은 이유는 짧은 주기로 `SCHED_EXEC_LOG`에 행이 쌓여 대시보드 실행 현황이 알림 Job으로 채워지기 때문이다.

## 4. 실패 확인 구간

- 구간은 `[지난 확인 시각, 지금 - 10초)`이다. 확인 직전에 끝난 실패가 아직 커밋되지 않았을 수 있어 10초 늦게 확인한다.
- 첫 구간은 서버 시작 시각부터다. 마지막 확인 시각은 메모리에만 두므로 서버가 꺼져 있던 동안의 실패는 알리지 않는다.
- 조회가 실패하면 다음 확인에서 같은 구간부터 다시 조회한다.
- 전송이 실패한 알림은 다시 보내지 않는다.
- 실패가 없으면 메시지를 보내지 않는다.

### 알림 후 쉬는 시간

실패가 계속될 때 1분마다 메시지가 오지 않도록, 알림을 보낸 뒤 10분(`failure-quiet-period`) 동안은 확인하지 않는다.

- 확인 시작 시각은 그대로 두므로, 쉬는 시간이 끝나면 그동안 쌓인 실패를 한 구간으로 조회해 한 메시지로 보낸다.
- 그 뒤 실패가 없는 확인이 한 번 지나면, 다음 첫 실패는 다시 1분 안에 보낸다.
- 단계별로 따로 쉬지 않고 전체가 같이 쉰다. 쉬는 중에 다른 단계가 새로 실패해도 다음 묶음에 함께 나온다.
- Prometheus Alertmanager의 `group_wait`(첫 알림 전 대기)와 `group_interval`(이어지는 실패 묶음 간격)과 같은 방식이다. 상태(실패 중, 해결됨)를 관리하지 않으므로 해결 알림은 없고, 하루 요약이 그 역할을 일부 한다.

## 5. 전송 재시도

| 상황 | 처리 |
|---|---|
| 연결 실패, 시간 초과, 5xx | 1초, 2초 쉬고 최대 3회 시도 |
| 429 Too Many Requests | 응답의 `retry_after`(초)만큼 기다린 뒤 재시도. 30초를 넘으면 포기 |
| 그 밖의 4xx(토큰, 채팅 ID 오류 등) | 다시 보내도 같으므로 바로 포기 |

- 연결 제한 3초, 요청 제한 10초(External API 기본값과 같음)
- 모든 시도가 실패하면 warn 로그만 남기고 예외를 던지지 않는다.
- 메시지가 4096자(텔레그램 최대 길이)를 넘으면 잘라서 보낸다.
- Bot API는 URL에 토큰이 들어가므로 요청 URL과 예외 메시지를 로그에 남기지 않는다.

## 6. 명령 응답

| 명령 | 답 |
|---|---|
| `/status` | 오늘(한국 시간 0시~지금) 수집, 가공, 적재 현황. 하루 요약과 같은 문구 |
| `/fail` | 수집, 가공, 적재, 자동 등록 실패를 합친 최근 10건(시각, 단계, 대상, 오류 100자) |
| `/help`, `/start`, 그 밖의 메시지 | 명령 목록 |

### 수신 방식: getUpdates 롱 폴링

서버가 1초 간격으로 `getUpdates`(최대 25초 대기)를 호출해 새 메시지를 받는다. 새 메시지가 오면 대기가 바로 끝나므로 1~2초 안에 답한다.

웹훅을 쓰지 않은 이유:

- 웹훅은 텔레그램이 접속할 공개 HTTPS 경로가 필요하다. Traefik, UI nginx 경로, Security 설정(로그인, CSRF 예외), `secret_token` 검사가 추가되고 외부에서 들어오는 입구가 하나 늘어난다.
- 프록시 경로에 문제가 생기면 봇도 함께 멈춘다. 폴링은 백엔드가 살아 있으면 동작한다.
- 로컬에서 별도 터널 없이 테스트할 수 있다.
- 받는 사람 한 명, 하루 몇 번의 명령이라 웹훅의 장점이 필요 없다. 서버를 여러 대로 늘리면 웹훅으로 바꾼다.

### 동작 규칙

- 설정된 채팅 ID에서 온 메시지에만 답한다. 다른 채팅은 무시하고 로그만 남긴다.
- 보낸 지 60초가 지난 메시지에는 답하지 않는다. 서버가 꺼져 있는 동안 보낸 명령에 한꺼번에 답하지 않기 위해서다.
- 오프셋은 메모리에만 둔다. 텔레그램이 `offset`보다 작은 메시지를 확인 처리하므로 재시작해도 확인된 메시지는 다시 오지 않는다.
- 메시지 하나를 처리하다 오류가 나도 오프셋은 올라가서 같은 메시지를 다시 받지 않는다. DB 조회 오류는 "조회 중 오류" 문구로 답한다.
- 조회가 실패하면(연결 오류, 409 등) 경고 로그를 남기고 30초 쉰다.
- 롱 폴링이 스케줄 스레드를 최대 25초 잡고 있으므로 `spring.task.scheduling.pool.size=2`로 실패 알림과 하루 요약이 늦어지지 않게 한다.

### 한 봇은 한 곳에서만 받는다

한 봇 토큰으로 두 곳(예: 운영과 로컬)이 동시에 `getUpdates`를 호출하면, 텔레그램이 먼저 기다리던 요청을 `409 Conflict: terminated by other getUpdates request`로 끊는다. 한쪽이 확인 처리한 메시지는 다른 쪽에 오지 않는다.
운영과 로컬을 같이 켜야 하면 테스트용 봇을 따로 만들거나 로컬의 `commands-enabled`를 끈다. `sendMessage`는 여러 곳에서 동시에 호출해도 된다.

## 7. 시간대

- 메시지의 시각과 하루 요약 범위는 Asia/Seoul 기준이다.
- DB의 `TIMESTAMP`는 서버 시간대로 저장되므로, 한국 시간 범위를 서버 시간대로 바꿔 조회한다.
- 대시보드의 "오늘"은 서버 시간대 기준이므로 서버가 UTC이면 텔레그램 요약과 범위가 다를 수 있다.

## 8. 설정

```properties
app.telegram.enabled=${TELEGRAM_ENABLED:false}
app.telegram.bot-token=${TELEGRAM_BOT_TOKEN:}
app.telegram.chat-id=${TELEGRAM_CHAT_ID:}
app.telegram.connect-timeout=3000
app.telegram.read-timeout=10000
app.telegram.failure-alert-enabled=true
app.telegram.failure-check-interval=60000
app.telegram.failure-quiet-period=600000
app.telegram.daily-summary-cron=0 0 8 * * *
app.telegram.commands-enabled=true
spring.task.scheduling.pool.size=2
```

| 쓰고 싶은 기능 | 설정 |
|---|---|
| 모두(기본) | `TELEGRAM_ENABLED=true` |
| 명령으로만 확인 | 위에 더해 `APP_TELEGRAM_FAILUREALERTENABLED=false`, `APP_TELEGRAM_DAILYSUMMARYCRON=-` |
| 알림과 요약만 | 위에 더해 `APP_TELEGRAM_COMMANDSENABLED=false` |
| 모두 끔 | `TELEGRAM_ENABLED=false` 또는 지정하지 않음 |

- 환경변수 이름이 따로 없는 설정은 Spring 규칙대로 점은 `_`, 하이픈은 빼고 대문자로 쓴다.
- `daily-summary-cron`을 `-`로 두면 Spring이 하루 요약 스케줄을 등록하지 않는다.

- 기본값은 꺼짐이다. 꺼져 있거나 토큰, 채팅 ID가 비어 있으면 DB 조회와 텔레그램 호출을 하지 않는다.
- 켜져 있는데 토큰이나 채팅 ID가 비어 있으면 시작할 때 경고 로그를 남긴다.
- 토큰과 채팅 ID는 환경변수로만 지정하고 저장소에 올리지 않는다.

## 9. 봇 준비

1. BotFather에서 이 스케줄러 전용 봇을 만든다. 다른 봇과 토큰을 공유하지 않는다.
2. 만든 봇에게 아무 메시지나 보낸다.
3. `https://api.telegram.org/bot<토큰>/getUpdates`를 열어 `message.chat.id` 값을 확인한다.
4. 운영 서버의 환경변수에 `TELEGRAM_ENABLED=true`, `TELEGRAM_BOT_TOKEN`, `TELEGRAM_CHAT_ID`를 넣고 백엔드를 다시 시작한다.
5. (선택) BotFather에서 `/setcommands` → 봇 선택 → 아래 내용을 보내면 입력창에 명령 메뉴가 나온다.

```
status - 오늘 수집, 가공, 적재 현황
fail - 최근 실패 10건
help - 명령 목록
```

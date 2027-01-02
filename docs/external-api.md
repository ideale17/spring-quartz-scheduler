# External API 수집 설계

## 1. 개요

Data Pipeline Manager의 External API 기능은 외부 시스템의 데이터를 수집하고 원본 데이터와 실행 이력을 PostgreSQL에 저장한다.

주요 기능:

- 외부 API 설정 및 인증정보 관리
- 정적·동적 파라미터 처리
- LIST / RANGE 기반 반복 요청
- HTTP 요청 및 재시도
- 페이지 단위 데이터 수집
- 실행·요청·호출 이력 관리
- JSON / XML Raw Data 저장
- 실행 스냅샷 기반 실패 재처리

Quartz Job을 통한 예약 실행과 별도의 직접 실행 흐름에서 공통 수집 Service를 사용한다.

## 2. 주요 구성 요소

### API 설정 및 실행
- `ExternalApiService`: API 설정 등록·조회·수정·삭제 및 검증. 등록 요청의 자동 가공 설정(`autoConfigs`)은 `TransformAutoConfigService`로 같은 트랜잭션에서 검증·저장하며, 실패하면 API 등록도 롤백한다.
- API 복사: 화면이 원본 설정으로 등록 화면을 채우고 `copySourceExternalApiId`와 함께 등록한다. 인증 방식이 원본과 같고 비밀값(Key 값, Token, Basic 비밀번호)을 비워 두면 원본 값을 사용한다. 실행 이력, 수집 데이터, Job은 복사하지 않는다.
- API 목록 조회: 주소를 용도별로 나눈다. 두 주소의 검색조건(`apiName` 대소문자 구분 없는 부분 일치, `httpMethod`, `enabled`)과 정렬(최근 등록순)은 같다.
  - `GET /external-api/page`: API 관리 화면용. `page`(기본 1)와 `size`(기본 10, 최대 100)로 나눈 목록을 공통 응답 `PageDto`(`content`, `totalCount`, `page`, `size`)로 반환한다.
  - `GET /external-api/list`: Job 등록, 실행 이력 등 다른 화면의 API 선택 목록용. 전체 목록을 배열로 반환하므로 응답 형식을 바꾸지 않는다.
- `ExternalApiCallJob`: Quartz 기반 수집 실행 진입점
- `ExternalApiExecutionService`: 외부 API 전체 실행 흐름

### 파라미터 처리
- `DynamicParameterResolver`: 동적 날짜·시간 파라미터 계산
- `ExternalApiParameterCombinationService`: LIST / RANGE 조합 생성

### 실행 이력 및 데이터 저장
- `ExternalApiExecutionLogService`: 실행 단위 이력 관리
- `ExternalApiRequestLogService`: 논리적 요청과 파라미터 이력
- `ExternalApiCallLogService`: HTTP 호출 시도별 이력
- `ExternalApiExecutionSnapshotService`: 실행 설정 스냅샷 및 복원
- `CollectRawDataService`: HTTP 응답 원본 저장

## 3. 데이터 수집 흐름

실행 진입점은 요청한 곳에 따라 나뉜다.

- Quartz Job: `ExternalApiExecutionService.execute()`가 수집이 끝날 때까지 Job 스레드에서 처리한다. Job 이력의 성공과 실패가 수집 결과를 따라야 하기 때문이다.
- 화면의 즉시 실행, 이어서 실행, 처음부터 재실행: `start()`, `resume()`, `restart()`가 설정 검증, 실행 이력 시작, 스냅샷 저장까지 마치고 `202 Accepted`와 `executionId`를 반환한다. 수집은 전용 스레드풀(`ExternalApiExecutorConfig`)에서 처리하고 결과는 실행 이력에 남긴다.

전용 스레드풀의 동시 실행 수는 `external-api.manual-execution-threads`(기본 4)로 정한다. 대기열이 없으므로 모두 사용 중이면 실행을 `FAILED`로 남기고 `409`로 안내한다.

같은 External API는 요청한 곳과 관계없이 동시에 한 번만 실행한다. 이미 실행 중이면 화면 요청은 `409`로 거절하고, Quartz 실행은 그 회차를 건너뛰어 Job 이력에 실패로 남긴다. 두 경우 모두 API 실행 이력은 만들지 않으므로 텔레그램 수집 실패 알림도 보내지 않는다.

```text
External API 실행
       |
       v
API 설정 및 파라미터 조회
       |
       v
실행 ID 생성 및 실행 이력 시작
       |
       v
실행 설정 스냅샷 저장
       |
       v
동적 파라미터 계산
       |
       v
LIST / RANGE 조합 생성
       |
       v
조합별 페이징 및 HTTP 요청
       |
       +-- 실패 시 재시도 정책 적용
       |
       v
요청 이력 / 호출 이력 / Raw Data 저장
       |
       v
실행 성공 또는 실패 상태 기록
```

- 실행마다 `executionId`를 생성한다.
- Quartz에서 실행된 경우 `fireInstanceId`를 함께 전달한다.
- API 설정 및 파라미터는 실행 시작 시 조회한다.
- 조합별 요청은 순차적으로 처리한다.
- 수집 결과와 호출 상태는 관련 Service를 통해 저장한다.

## 4. 파라미터 처리

### 값 유형

`DynamicParameterResolver`는 다음 유형을 처리한다.

- `STATIC`: 등록된 고정값 사용
- `CURRENT_DATE`: 실행 기준 날짜를 형식에 따라 변환
- `CURRENT_TIME`: 실행 기준 시간을 형식에 따라 변환
- `CURRENT_DATETIME`: 실행 기준 날짜·시간을 형식에 따라 변환

동적 파라미터는 실행 기준 시각과 `valueFormat`, `offsetUnit`, `offsetValue`를 이용한다.

### 반복 방식

`ExternalApiParameterCombinationService`에서 처리한다.

- `NONE`: 단일 값
- `LIST`: 등록된 고정값 목록 반복
- `RANGE`: 날짜 범위를 일정 간격으로 반복

현재 LIST는 STATIC 값만, RANGE는 CURRENT_DATE 값만 허용한다.

RANGE는 DAY / MONTH / YEAR 단위의 반복을 지원한다. 기존 오프셋 적용 후 반복 범위를 계산한다.

각 파라미터 조합은 HEADER, QUERY, BODY 위치별로 구성한다.

**반복 관련 상한은 실행 1회 최대 요청 수(`application.properties`의 `external-api.max-total-request-count`, 기본 3,000개) 하나로 관리한다.** 조합 하나는 최소 한 번 호출하므로 개별 반복 파라미터의 LIST 입력 또는 RANGE 생성 값과 전체 파라미터 조합 수도 이 값을 넘을 수 없다. 여러 반복 파라미터의 값 개수를 곱해 조합 수를 계산하며, 등록·수정과 실행 시 조합 상한을 검사한다. 등록·수정 화면은 `GET /external-api/limits`로 같은 값을 받아 사용한다.

동일한 위치에 같은 이름의 파라미터를 중복 등록하는 것은 허용하지 않는다.

## 5. 페이징 처리

`ExternalApiExecutionService.executePagePagination()`을 사용한다.

현재 페이징 구현은 다음 방식을 지원한다.

- 페이징 유형: `PAGE`
- 종료 판단: `TOTAL_COUNT`
- 페이지 번호 및 페이지 크기를 QUERY 또는 BODY에 전달
- JSON/XML 응답에서 전체 데이터 건수 추출

페이징 흐름:

1. 현재 조합의 시작 페이지를 설정한다.
2. 페이지 번호와 크기를 요청 파라미터에 적용한다.
3. HTTP 요청을 실행한다.
4. 응답에서 전체 건수를 조회한다. 읽을 수 없으면 HTTP 200이어도 호출을 실패로 기록하고 원본을 저장하지 않는다.
5. 마지막 페이지이면 종료하고, 아니면 다음 페이지로 이동한다.

파라미터 조합마다 페이지 번호를 새로 초기화한다.

전체 실행의 `requestSequence`는 조합이 바뀌어도 계속 증가한다.

한 실행에서 허용하는 최대 논리적 요청 수는 `external-api.max-total-request-count` 설정값(기본 3,000개)이다. 저장 시에는 조합 수만 검사하므로, 페이징을 사용하면 조합 수가 상한 이하여도 페이지 요청 합계가 상한을 넘는 시점에 실행이 중단된다. 모든 조합의 페이지 요청을 합산하며 재시도는 같은 논리적 요청에 속한다. 페이징 설정의 `maxRequestCount`는 각 조합에 적용되고 기본값은 100이다.

## 6. HTTP 재시도

`ExternalApiExecutionService.executeRequest()`에서 재시도한다.

최대 시도 횟수는 다음과 같다.

```text
최대 시도 횟수 = 1 + maxRetryCount
```

재시도 설정이 비활성화된 경우 한 번만 시도한다.

현재 재시도 대상:

- 통신 오류 (`ResourceAccessException`)
- HTTP 408
- HTTP 429
- HTTP 5xx

그 외 오류는 기본적으로 재시도하지 않는다.

재시도 간격은 설정된 `retryIntervalSec`을 사용한다.

동일한 논리적 요청의 재시도는 기존 `requestId`를 공유하며, 각 호출 시도는 별도 이력으로 기록된다.

## 7. 실행 및 요청 이력

수집 이력은 세 가지 수준으로 구분한다.

| 구분        | 의미                  |
| --------- | ------------------- |
| Execution | External API 전체 실행  |
| Request   | 파라미터 조합·페이지별 논리적 요청 |
| Call      | 실제 HTTP 호출 및 재시도    |

주요 식별자:

- `executionId`: 실행 단위 식별자
- `requestId`: 논리적 요청 식별자
- `requestSequence`: 실행 내 요청 순번
- `combinationNo`: 파라미터 조합 순번
- `pageNo`: 페이징 요청 번호
- `attemptNo`: 실제 호출 시도 번호
- `fireInstanceId`: Quartz 실행 식별자

요청 이력에는 실제 Query / Body 파라미터가 저장되며 민감정보는 기존 마스킹 정책을 적용한다.

호출 이력에는 HTTP 상태, 실행 시간, 성공·실패 정보가 기록된다.

실패 원인은 `ExternalApiErrorService`가 분류하여 실행 이력과 호출 이력의 `error_message`에 저장한다. 이 값은 화면과 텔레그램 알림에 표시된다.

- 통신 오류: 원인 예외(Caused by)를 확인하여 연결 시간 초과, 응답 대기 시간 초과, 응답 본문 수신 시간 초과, 연결 실패 등으로 구분한다. 응답이 시작된 뒤 본문을 읽다가 발생한 시간 초과는 `ResourceAccessException`이 아닌 `RestClientException`으로 전달된다.
- HTTP 오류: 상태별 설명과 상태코드를 저장한다.
- 응답의 오류 코드: 실패한 호출의 `returnReasonCode` 또는 `resultCode`를 저장하고, 공공데이터포털 오류이면 설명을 붙인다. 알 수 없는 오류는 코드만 저장한다.
- 직접 판단한 오류: `ExternalApiProcessException`의 메시지를 그대로 저장한다. 이 예외의 메시지에는 요청 값, 응답 원문, 인증정보를 넣지 않는다.
- 그 외 오류: 가장 안쪽 원인의 예외 이름만 저장한다.

다른 예외의 메시지와 응답 본문에는 인증정보가 포함될 수 있으므로 저장하지 않는다. 스택 트레이스는 서버 로그에서 확인한다.

성공한 HTTP 응답은 Raw Data로 저장하고 `requestId` 및 `executionId`와 연결한다.

`GET /external-api/call-history`는 실행 단위 이력을 조회한다.

- `externalApiId`: External API 식별자와 정확히 일치하는 실행만 조회한다.
- `status`: `RUNNING`, `SUCCESS`, `FAILED`
- `startDate`, `endDate`: 처리 일시 기준. 처리 일시는 종료 일시이며, 실행 중이라 종료 일시가 없으면 시작 일시를 사용한다.
- `fireInstanceId`: Quartz 실행 식별자

성공·실패 실행의 처리 일시는 종료 일시이므로 대시보드의 오늘 수집 성공·실패 건수와 같은 기준으로 조회된다. 목록 정렬은 시작 일시 내림차순이다.

응답에는 재처리 방식(`reprocessMode`: `RESTART`, `RESUME`, 일반 실행은 null)과 재처리 원본 실행(`sourceExecutionId`)이 포함된다. 화면의 '실행 구분'(스케줄/즉시, `fireInstanceId`)과 '재처리'(`reprocessMode`)는 서로 다른 기준이므로 별도 열로 표시한다.

`GET /external-api/call-history/detail`은 한 실행의 호출 시도 이력을 페이지 단위로 조회한다.

- `executionId`: 조회할 실행 식별자(필수)
- `failedOnly`: `true`이면 실패한 호출 시도만 조회한다. 기본값은 `false`이다.
- `page`, `size`: 페이지 번호(기본 1)와 페이지당 건수(기본 50, 최대 100)

응답의 `totalCount`와 `failedCount`는 `failedOnly`와 관계없이 실행 전체의 호출 시도 건수와 실패 건수이다.

`GET /external-api/call-history/status`는 `executionIds`로 지정한 실행(최대 100건)의 상태, 오류 메시지, 요청 수, 마지막 조합 순번을 조회한다. 실행 이력 화면은 진행 중인 실행이 있을 때만 이 API를 반복 조회한다. 목록 조회는 전체 호출 이력을 집계하므로 반복 조회에 사용하지 않는다.

## 8. 실행 스냅샷 및 재처리

### 실행 스냅샷

일반 실행 시 `ExternalApiExecutionSnapshotService.saveSnapshot()`을 사용한다.

스냅샷에는 다음 정보가 포함된다.

- API URL 및 HTTP Method
- 재시도 설정
- 파라미터 및 반복 설정
- 페이징 설정
- 실행 기준 시각
- 스냅샷 버전

현재 스냅샷 버전은 1이다.

API 인증 비밀값은 스냅샷의 API 인증 설정에서 제외한다. 다만 일반 파라미터 값은 저장되므로, 민감한 값이 포함될 가능성도 별도로 검토해야 한다.

### 실패 재처리

`ExternalApiExecutionService.restart()`를 사용한다.

1. 재처리 대상 실행의실패 상태를 확인한다 .
2. 원본 실행 관계를 따라 최초 실행을 찾는다.
3. 최초 실행의 설정 스냅샷을 조회한다.
4. 당시 API 설정·파라미터·페이징 설정을 복원한다.
5. 현재 유효한 인증 설정 및 비밀값을 적용한다.
6. 최초 실행 기준 시각을 사용하여 전체 수집을 처음부터 실행한다.

`RESTART`는 **실패한 요청만 다시 호출하는 방식이 아니라 전체 수집을 처음부터 재실행한다.**

### 이어서 실행

`ExternalApiExecutionService.resume()`을 사용한다. (`POST /external-api/resume`)

1. 재처리 대상 실행의 실패 상태를 확인하고 최초 실행까지 추적한다.
2. 최초 실행의 설정 스냅샷과 기준 시각으로 파라미터 조합을 다시 만든다. 조합 순번은 최초 실행과 같다.
3. 재처리 대상 실행의 마지막 요청으로 시작 지점을 정한다. 실행은 요청이 최종 실패하면 바로 중단되므로 마지막 요청이 곧 멈춘 지점이다.
   - 마지막 요청이 실패: 그 조합과 페이지부터 다시 요청한다.
   - 원본이 저장된 요청은 호출 성공 기록이 없어도 성공으로 본다.
   - 마지막 요청이 성공(전체 최대 요청 수 초과 등): 페이징은 같은 조합의 다음 페이지, 페이징 미사용은 다음 조합부터 요청한다.
   - 재처리 실행이 첫 요청 전에 실패했다면 이전 실행의 마지막 요청을 사용한다.
4. 시작 조합 이전의 조합은 호출하지 않는다. 시작 조합만 멈춘 페이지부터 요청하고, 이후 조합은 페이징 시작 페이지부터 요청한다.
5. 이어받은 페이지도 조합별 요청 횟수에 포함하여 `TOTAL_COUNT` 종료 판단과 `maxRequestCount`를 최초 실행과 같게 계산한다.

화면에서는 `GET /external-api/call-history/resume-point`로 시작 조합, 전체·남은 조합 수, 재처리 여부를 조회한다.

주의 사항:

- 이전 실행과 이어서 실행 사이에 외부 데이터 건수가 바뀌면 페이지 경계가 달라져 일부 데이터가 누락되거나 중복될 수 있다.
- 마지막 요청이 성공한 페이지가 실제 마지막 페이지였다면 빈 다음 페이지를 한 번 더 요청한다.
- `combination_no`가 없는 과거 실행은 이어서 실행할 수 없다.

### 공통 규칙

재처리 방식은 `RESTART`, `RESUME`이다. 모두 새로운 `executionId`를 생성하고 원본 실행과 요청 관계를 이력에 기록한다.

같은 실패 실행은 한 번만 재처리할 수 있다. 이미 재처리한 실행을 다시 재처리하면 같은 데이터가 중복 수집되므로 거부하고, 가장 최근 재처리 실행에서 다시 시도하도록 안내한다. 동시에 들어온 요청은 `source_execution_id`의 부분 UNIQUE 인덱스로 하나만 저장한다.

서버가 종료되어 `RUNNING`으로 남은 실행은 다음 서버 시작 시 `FAILED`로 바뀐다. 자동으로 다시 실행하지 않으므로 필요하면 이어서 실행하거나 처음부터 재실행한다.

외부 API 설정이 변경되어도 원본 스냅샷을 사용하되, 현재 인증정보와 사용 여부는 별도로 확인한다.

## 9. 인증 및 보안

지원하는 인증 방식:

- `NONE`
- `API_KEY` (HEADER / QUERY)
- `BEARER`
- `BASIC`

민감한 인증정보는 기존 `AesGcmEncryptionService`를 통해 암호화하여 저장한다.

실행 과정에서는 다음 규칙을 유지한다.

- 실제 인증정보를 로그에 노출하지 않는다.
- 요청 이력에 민감 파라미터를 저장할 때 마스킹한다.
- 외부 API URL은 등록 및 실행 과정에서 검증한다.
- HTTP / HTTPS 프로토콜을 사용한다.
- 로컬 및 내부 네트워크 주소에 대한 기존 차단 정책을 유지한다.
- 이미 인코딩된 API Key의 이중 인코딩에 주의한다.
- 외부 응답은 신뢰할 수 없는 데이터로 취급한다.

URL 검증 변경 시 SSRF, DNS 재확인 및 리다이렉트 처리에 미치는 영향을 검토한다.

## 10. 변경 시 확인할 사항

External API 수집 기능 변경 시 다음을 확인한다.

- 동적 파라미터 계산 기준 시각
- LIST / RANGE 조합 수와 중복 검증
- 조합별 페이징 초기화
- 전체 요청 순번 및 요청 수 제한
- HTTP 재시도 대상과 최대 시도 횟수
- Execution / Request / Call / Raw Data 연관 관계
- 요청 파라미터 마스킹
- 스냅샷 버전 및 기존 데이터 호환성
- 재처리 시 원본 설정과 현재 인증정보의 적용 범위
- 데이터 중복 저장 및 외부 호출의 멱등성
- 기존 프론트엔드 API 계약

설계를 변경할 경우 정상 실행뿐 아니라 부분 실패, 재시도, 전체 재처리 상황을 함께 검증한다.

일반적인 코드 작성 규칙은 `AGENTS.md` 및 `docs/coding-conventions.md`를 따른다.

# Database 설계

## 1. 개요

Dynamic Scheduler는 PostgreSQL을 주요 데이터베이스로 사용하며, MyBatis를 통해 업무 데이터를 조회하고 저장한다.

Quartz는 JDBC JobStore를 사용하여 Job과 Trigger 정보를 영속화한다.

주요 데이터 관리 영역:

- Quartz Job 및 Trigger 정보
- Job 실행 이력
- External API 설정 및 수집 이력
- Raw Data
- Transform 규칙·작업·결과
- 사용자 및 권한 정보

DB 구조와 트랜잭션은 각 기능의 데이터 정합성 및 실행 안정성을 유지하도록 설계되어 있다.

## 2. 주요 설정 및 구성 요소

- PostgreSQL: 업무 및 Quartz 데이터 저장
- MyBatis: SQL 실행 및 Java 객체 매핑
- Mapper 인터페이스: Service와 SQL 연결
- Mapper XML: SQL 정의
- Spring Transaction: 트랜잭션 경계 및 롤백 관리
- Quartz JDBC JobStore: Job 및 Trigger 영속화

주요 설정:

```properties
spring.quartz.job-store-type=jdbc
spring.quartz.jdbc.initialize-schema=never
mybatis.mapper-locations=classpath:mapper/*.xml
mybatis.configuration.map-underscore-to-camel-case=true
```

PostgreSQL 프로필에서는 `PostgreSQLDelegate`를 사용한다.

실제 DB 접속정보와 환경별 설정은 해당 프로필 및 외부 설정 파일을 따른다.

## 3. 주요 데이터 구조

### Quartz

`QRTZ_` 접두사의 테이블을 사용한다.

- Job 정보
- Trigger 정보
- CRON / SIMPLE 스케줄 정보
- Scheduler 상태 및 잠금 정보

Quartz 데이터 변경은 기존 Scheduler API를 통해 수행한다.

### Scheduler 실행 이력

- `SCHED_EXEC_LOG`: Quartz Job 실행 이력

### External API

- `SCHED_EXTERNAL_API`: 외부 API 기본 설정
- `SCHED_EXTERNAL_API_PARAM`: 요청 파라미터 설정
- `SCHED_EXTERNAL_API_PARAM_REPEAT_VALUE`: LIST 반복 값
- `SCHED_EXTERNAL_API_PAGING`: 페이징 설정
- `SCHED_EXTERNAL_API_EXEC_LOG`: 전체 실행 이력
- `SCHED_EXTERNAL_API_EXEC_SNAPSHOT`: 최초 실행 설정 스냅샷
- `SCHED_EXTERNAL_API_REQUEST`: 논리적 요청 이력
- `SCHED_EXTERNAL_API_REQUEST_PARAM`: 실제 요청 파라미터 이력
- `SCHED_EXTERNAL_API_CALL_LOG`: HTTP 호출 시도 이력
- `SCHED_COLLECT_RAW_DATA`: 응답 원본 데이터

### Transform

- `SCHED_TRANSFORM_RULE`: 가공 규칙
- `SCHED_TRANSFORM_RULE_VERSION`: 가공 규칙 버전
- `SCHED_TRANSFORM_RULE_FIELD`: 규칙 버전별 추출 필드
- `SCHED_TRANSFORM_AUTO_CONFIG`: 자동 가공 설정
- `SCHED_TRANSFORM_TASK`: 가공 작업 및 실행 상태
- `SCHED_TRANSFORM_RESULT`: 가공 결과
- `SCHED_AUTO_TASK_REGISTRATION`: 자동 가공·적재 작업 등록 요청

### 사용자 및 권한

- `APP_USER`
- `APP_ROLE`
- `APP_USER_ROLE`

실제 컬럼과 제약조건은 PostgreSQL 스키마를 기준으로 확인한다.

## 4. 데이터 관계 및 정합성

### External API

- API 설정은 여러 파라미터와 실행 이력을 가질 수 있다.
- 실행 이력은 `executionId`로 식별한다.
- 하나의 실행에 여러 논리적 요청이 존재할 수 있다.
- 하나의 논리적 요청은 재시도에 따라 여러 호출 이력을 가질 수 있다.
- Raw Data는 해당 실행 및 요청과 연결된다.
- 재처리 실행은 원본 실행 및 요청과의 관계를 유지한다.
- 최초 실행 스냅샷은 실행 ID를 기준으로 관리한다.

### Transform

- 가공 규칙은 여러 버전을 가질 수 있다.
- 각 버전은 별도의 추출 필드 설정을 가진다.
- 가공 작업은 Raw Data와 특정 규칙 버전을 참조한다.
- 가공 결과는 해당 가공 작업을 참조한다.
- 하나의 가공 작업에는 최대 하나의 결과가 저장되도록 UNIQUE 제약조건이 설정되어 있다.

주요 데이터 관계는 외래키 및 UNIQUE 제약조건으로 관리한다.

데이터 관계를 변경할 경우 기존 이력 및 참조 데이터에 미치는 영향을 확인한다.

### 자동 작업 등록 요청

`TRANSFORM` 요청은 원본과 가공 규칙 버전을, `LOAD` 요청은 가공 결과와 적재 모델 버전을 기준으로 한 건씩 저장한다. 등록이 완료된 요청은 생성된 작업 또는 이미 존재한 작업을 참조한다. 등록 상태는 실제 가공·적재 작업의 실행 상태와 별도로 관리한다.

요청 Mapper는 등록 예정 시각이 지났거나 시각이 비어 있는 `PENDING` 요청을 조회한다. 작업 생성과 등록 완료에는 같은 트랜잭션에서 요청 행 잠금을 사용한다. 실패를 기록할 때 다음 등록 시각을 지정하면 `PENDING`으로 유지하고, 지정하지 않으면 `FAILED`로 확정한다. 실패를 기록하기 전에 다른 처리자가 상태나 시도 횟수를 변경했다면 기존 결과를 덮어쓰지 않는다.

기존 DB에는 `20261207_auto_task_registration.sql`로 요청 테이블을 추가한다. 자동 적재 등록 대상을 이 테이블로 전환할 때는 이전 버전에서 수집·가공·적재가 더 이상 실행되지 않도록 중지한 뒤 `20261207_auto_task_registration_backfill.sql`을 적용하고 새 버전을 시작한다. 이 스크립트는 기존 자동 적재 등록 대기와 완료·기등록·실패 이력을 옮긴다. 이미 새 요청이 있는 이력은 유지하며 기존 `FAILED` 건은 자동 재시도 대상으로 바꾸지 않는다. 기존 `PENDING` 건에는 시도 횟수 0을, 완료 또는 실패 이력에는 시도 횟수 1을 기록한다. 이관 대상의 가공 결과나 완료·기등록 이력에 필요한 적재 작업이 없으면 제약 위반으로 이관이 롤백된다.

### 적재 대상 테이블

데이터 적재 모델은 설정한 스키마(`analysis.load.target-schemas`, 기본값 `public`, 쉼표로 여러 개)의 일반 테이블 중 다음 규칙에 맞는 테이블을 적재 대상으로 선택할 수 있다. 모델 등록·수정 검증, 대상 컬럼 조회, 적재 실행이 모두 같은 규칙(`AnalysisTargetTablePolicy`)을 사용한다.

- `analysis_load_source_id`(적재 작업 ID)와 `source_item_no`(가공 결과 항목 순번) 컬럼이 있어야 한다. 적재 시스템이 채우는 값이며 필드 매핑 대상이 아니다.
- 스키마와 테이블 이름은 소문자, 숫자, `_`만 사용한다.
- 뷰와 파티션 하위 테이블은 제외한다. 파티션 테이블은 상위 테이블을 선택한다.
- 권장: `UNIQUE (analysis_load_source_id, source_item_no)`와 `sched_analysis_load_source`를 참조하는 FK, 기본키(identity 또는 시퀀스)를 둔다.
- `analysis_load_source_id`, `source_item_no`, `created_at`과 identity·생성·시퀀스 기본값 컬럼은 시스템 관리 컬럼으로 매핑에서 제외한다.

`GET /analysis-model/target-tables`는 규칙에 맞는 테이블 목록(스키마, 테이블, 테이블 설명)을 반환한다. 적재 저장 SQL의 테이블 이름은 규칙 검증 후 따옴표로 감싼 값만 사용한다. 모델을 만든 뒤에는 대상 테이블을 바꿀 수 없다.

### 범위 교체 적재

적재 모델의 `LOAD_STRATEGY`는 기본값 `APPEND`(기존처럼 계속 추가)와 `REPLACE_SCOPE`(같은 범위를 다시 적재하면 이전 적재분 교체) 중 하나다. `REPLACE_SCOPE` 모델은 `SCHED_ANALYSIS_MODEL_SCOPE_PARAM`에 범위를 판단할 External API 요청 파라미터 이름(예: `LAWD_CD`, `DEAL_YMD`)을 한 개 이상 등록한다. 이름은 요청 파라미터와 대소문자까지 같아야 한다. 모델 등록과 수정 화면은 `GET /transform-auto-config/linked-apis`로 가공 규칙에 연결된 API(연결 설정과 API가 모두 사용 중인 것)를 조회하고, 그 API들의 파라미터를 범위 파라미터 후보로 보여준다.

- 적재에 성공하면 원본 요청의 파라미터에서 범위 파라미터 값을 골라 이름순으로 정렬한 JSON 객체(`{"DEAL_YMD":"202401","LAWD_CD":"11110"}`)를 표시용 `SCOPE_KEY`로, 그 SHA-256 16진수 값을 비교용 `SCOPE_HASH`로 저장한다. 같은 범위 판단과 묶음, 인덱스에는 `SCOPE_HASH`만 사용하므로 파라미터 수나 값 길이에 제한이 없고 값에 구분 문자가 있어도 다른 범위와 섞이지 않는다. 함께 이어서 실행(`RESUME`)을 거슬러 올라간 최초 실행 ID인 `SCOPE_CHAIN_ID`를 같은 트랜잭션에 저장한다. 같은 이름의 파라미터가 여러 개면 Query 위치를 우선한다. 범위 파라미터가 요청에 없으면 적재가 실패한다.
- 처음부터 재실행(`RESTART`)과 다른 External API의 실행은 별도 실행 묶음이다. 따라서 범위가 같으면 API가 달라도 교체 대상이 된다.
- 적재 Job은 적재 처리 후 같은 범위를 서로 다른 실행 묶음이 적재한 범위를 최대 100개 골라 범위마다 별도 트랜잭션으로 정리한다. 모델과 범위 해시 순서로 지난번에 본 범위 다음부터 고르고, 끝까지 보면 처음부터 다시 고른다. 그래서 새 묶음이 완료되지 않아 정리하지 못하는 범위가 있어도 다른 범위가 차례대로 정리된다. 마지막 위치는 메모리에만 두므로 서버를 재시작하면 처음부터 고른다.
- 실행 묶음은 묶음에 성공한 실행이 있고, 묶음이 받은 원본 수와 그중 이 모델로 적재에 성공한 원본 수가 같을 때 완료로 본다. 실행이 중간에 실패하면 이미 받은 범위도 이어서 실행으로 성공할 때까지 교체하지 않는다.
- 완료된 실행 묶음 중 시작 일시가 가장 늦은 묶음만 남기고, 그보다 이전 묶음의 성공 적재는 실거래 테이블 행을 삭제한 뒤 `REPLACED_AT`, `REPLACED_BY_LOAD_SOURCE_ID`를 기록한다. 상태는 `SUCCESS`로 유지한다.
- 끝나지 않은 새 실행 묶음은 이전 적재분을 지우지 않는다. 실패한 실행을 이어서 실행해 완료되면 그때 교체한다.
- 같은 원본을 모델 버전을 바꿔 다시 적재하면, 완료 여부를 따지지 않고 그 적재 트랜잭션에서 이전 적재분을 바로 교체한다.
- 기존 DB에는 `20261214_analysis_load_scope.sql`로 컬럼과 테이블을 추가한다. 이미 적재된 데이터는 백업 후 모델을 `REPLACE_SCOPE`로 바꾸고 `20261214_analysis_load_scope_backfill.sql`로 범위를 채우면 이후 적재 Job이 정리한다.

## 5. MyBatis 데이터 접근

프로젝트는 Mapper 인터페이스와 Mapper XML을 사용한다.

### Mapper 역할

- Service에서 Mapper 메서드를 호출한다.
- Mapper XML에 SQL을 정의한다.
- SQL 파라미터는 `#{}` 바인딩을 우선 사용한다.
- 단순 컬럼 매핑은 underscore-to-camel-case 설정을 활용한다.
- 복잡한 조회는 필요한 경우 명시적인 매핑을 사용한다.

### SQL 작성 기준

- 가능한 경우 표준 SQL을 우선한다.
- PostgreSQL 전용 기능이 필요한 경우 기존 구현을 유지한다.
- 필요한 컬럼을 명시적으로 조회한다.
- 정렬과 페이징은 안정적인 결과 순서를 고려한다.
- Nullable 값은 필요에 따라 `jdbcType`을 명시한다.

구체적인 Java 및 SQL 작성 스타일은 `docs/coding-conventions.md`를 따른다.

### 대시보드 데이터 처리 현황

- `GET /dashboard/info`의 `externalApiId`는 `pipelineSummary`에만 적용한다. 생략하면 전체 API를 집계한다. 기존 Job 요약, 최근 실패 Job과 `pipelineJobs`는 시스템 전체 기준이다.
- 데이터 처리 현황은 수집, 가공, 적재 3단계로 집계한다. 처리 실적은 서버 날짜의 자정부터 `queriedAt` 직전까지를 기준으로 하며, 조회 시점의 작업 상태를 사용한다.
- 수집 실행·성공·실패는 API 실행 이력 건수이며, API 실행 이력 화면과 같이 `COALESCE(FINISHED_AT, STARTED_AT)` 기준으로 집계한다. 실행은 진행 중(`RUNNING`)을 포함하므로 성공과 실패의 합보다 클 수 있다. 수집 데이터 건수는 `COLLECTED_AT` 기준 Raw Data 건수로 별도 집계한다.
- 가공과 적재는 작업 등록을 `CREATED_AT`, 성공·실패를 `FINISHED_AT` 기준으로 집계한다. 적재 집계의 단위는 적재 작업 건수이며 자동 등록과 수동 등록을 모두 포함한다.
- 현재 대기는 기간과 관계없이 가공 작업과 적재 작업 `STATUS`의 `PENDING`을 각각 집계한다.
- 자동 적재 등록 실패는 `SCHED_AUTO_TASK_REGISTRATION`에서 `LOAD` 유형의 최종 `FAILED` 요청을 `UPDATED_AT` 기준으로 집계한다. 재시도를 기다리는 요청은 `PENDING`이므로 제외한다.
- `pipelineJobs`는 Quartz에 등록된 Job 중 클래스가 `JobClassRegistry`에 등록된 모든 Job의 스케줄 상태와 최근 실행 결과를 제공한다. 실행 이력은 Job 이름과 그룹으로 구분한다.

### 적재 대상 조회

- `GET /analysis-load/list`는 적재 모델별 가공 결과와 적재 상태를 조회한다. `loadStatus`를 생략하거나 `ALL`로 지정하면 기존 조회 조건을 사용한다.
- `loadStatus=UNREGISTERED`는 현재 적재 모델 버전에 연결된 가공 규칙 버전과 일치하고, 같은 적재 모델 버전과 Raw Data로 등록된 작업이 없는 결과를 조회한다. 대기, 진행 중, 완료, 실패 작업이 모두 등록 이력에 해당한다.
- `PENDING`(대기), `RUNNING`(진행 중), `SUCCESS`(완료), `FAILED`(실패)는 현재 적재 모델 버전에서 해당 가공 결과로 등록한 작업의 상태를 기준으로 조회한다.
- `loadMode=AUTO`는 현재 적재 모델 버전과 일치하며 자동 적재 등록 상태가 있는 결과를 조회한다. `MANUAL`은 나머지 결과를 조회하며, `loadMode` 생략 시 모든 방식을 조회한다.
- 날짜, 적재 상태 및 적재 방식 조건은 페이지를 나누기 전에 적용하며, 목록과 `totalCount`에 같은 조건을 사용한다.
- 지원하지 않는 적재 상태 또는 적재 방식 값을 전달하면 `400 Bad Request`를 반환한다.

### 적재 실행 이력 조회

- `GET /analysis-load/history`는 적재 작업(`SCHED_ANALYSIS_LOAD_SOURCE`) 한 건을 한 행으로 반환한다. 적재 모델과 버전에 상관없이 모든 적재 작업을 대상으로 한다.
- `externalApiId`는 Raw Data의 External API와 정확히 일치하는 작업을, `analysisModelId`는 해당 적재 모델의 모든 버전 작업을 조회한다. 둘 다 생략할 수 있다.
- `status`는 `PENDING`, `RUNNING`, `SUCCESS`, `FAILED`를 지원하며, 생략하면 모든 상태를 조회한다. 그 밖의 값은 `400 Bad Request`를 반환한다.
- `startDate`, `endDate`는 처리 일시 기준이다. 처리 일시는 종료 일시, 시작 일시, 등록 일시 중 처음 값이 있는 일시이며 응답의 `processedAt`에 담는다. 성공·실패 작업은 종료 일시를 사용하므로 대시보드의 오늘 적재 성공·실패 건수와 같은 기준으로 조회된다.
- `loadMode`는 적재 대상 관리와 같은 기준으로, 가공 작업에 같은 적재 모델 버전의 자동 적재 상태가 있으면 `AUTO`, 아니면 `MANUAL`이다.
- 정렬은 처리 일시와 적재 작업 ID의 내림차순이다.
- `currentModelVersionNo`는 적재 모델의 현재 버전, `retryModelVersionNo`는 재적재할 때 쓸 모델 버전이다. `reloadedYn`은 실패한 작업의 Raw Data를 같은 모델로 다시 적재했거나 적재할 예정이면 `Y`이다.
- 범위 교체 모델의 적재 작업은 `scopeKey`를, 교체된 작업은 `replacedAt`과 대신 남은 적재 작업 ID(`replacedByLoadSourceId`)를 함께 반환한다.

### 실패 건 재적재

`POST /analysis-load/retry?analysisLoadSourceId=`는 실패한 적재 작업 한 건을 저장된 가공 결과로 다시 적재하도록 대기 상태로 등록한다. 수집과 가공은 다시 하지 않는다. 적재 저장은 한 트랜잭션이므로 실패한 작업이 대상 테이블에 남긴 행은 없다.

- 적재 모델 버전이 그대로이거나 현재 모델 버전이 다른 가공 규칙 버전을 사용하면, 실패했을 때의 모델 버전으로 다시 적재한다. 이때 실패한 작업을 `PENDING`으로 되돌린다. 시도 횟수는 유지하고 이전 실패 사유는 지운다. 종료 일시는 Worker가 선점할 때 비우므로, 대기 중에는 이력 목록에서 실패했을 때의 처리 일시를 유지한다.
- 적재 모델이 새 버전이고 가공 규칙 버전이 같으면 현재 모델 버전의 새 작업을 등록하고, 실패한 작업은 이력으로 남긴다.
- 대상 테이블과 적재 방식은 모델 버전별로 저장하지 않으므로 항상 현재 설정을 따른다.
- 적재 모델이 사용 중지 상태이면 `409 Conflict`와 조치 방법을 반환한다.
- 같은 Raw Data를 이 모델로 이미 적재했거나 대기, 실행 중인 작업이 있으면 등록하지 않는다. 동시 요청은 Raw Data 행을 잠가 한 건만 처리한다.
- 같은 조건을 재수집한 데이터는 Raw Data가 다르므로 중복으로 보지 않는다.

### 적재 데이터 조회

- 모델 선택에는 기존 `GET /analysis-model/list`를 사용한다.
- `GET /analysis-load/results?analysisModelId=1&page=1&size=50`은 인증된 사용자가 호출할 수 있다. `page`는 1부터 시작하고 `size`는 1~100까지 허용한다. 생략 시 각각 1과 50을 사용한다.
- 응답은 적재 모델(`model`), 대상 테이블의 컬럼 정보(`columns`), 해당 페이지의 실제 적재 행(`content`), 전체 행 수(`totalCount`), `page`, `size`를 제공한다. 행 객체의 키는 DB 컬럼명이며 SQL NULL은 JSON null로 반환한다.
- 모델에 등록된 허용 테이블의 모든 행을 대상으로 한다. 모델 사용 여부와 현재 매핑 버전에 상관없이 이미 저장된 데이터를 검토할 수 있다.
- 전체 건수와 페이지는 하나의 읽기 전용 `REPEATABLE READ` 트랜잭션에서 조회한다. 기본키 전체를 내림차순으로 정렬하며, 읽을 수 있는 기본키가 있어야 한다. 비어 있는 테이블이나 마지막 페이지를 넘긴 요청의 `content`는 빈 배열이다.
- SQL 식별자는 서버가 허용 테이블과 DB 메타데이터를 확인해 인용 처리한 값만 사용한다.

## 6. 트랜잭션 관리

Spring의 `@Transactional`을 사용하여 업무 단위의 트랜잭션을 관리한다.

### 기본 원칙

- 여러 DB 변경을 하나의 업무 단위로 처리해야 하면 트랜잭션을 사용한다.
- 기존 트랜잭션 전파 속성을 임의로 변경하지 않는다.
- 예외 발생 시 기존 롤백 동작을 유지한다.
- 외부 API 통신과 같은 장시간 작업을 불필요하게 DB 트랜잭션에 포함하지 않는다.

### Transform 트랜잭션

현재 가공 작업은 다음과 같이 분리되어 있다.

- 대기 작업 선점: `REQUIRES_NEW`
- 개별 작업 가공 및 결과 저장: `@Transactional`
- 실패 상태 기록: `REQUIRES_NEW`

작업 선점은 실제 가공 전에 커밋한다.

가공 결과 저장과 SUCCESS 상태 변경은 하나의 트랜잭션으로 처리한다.

개별 작업에서 예외가 발생하면 해당 실행 트랜잭션을 롤백하고, 실패 상태는 별도의 트랜잭션에서 기록한다.

## 7. 락 및 동시성 제어

Transform 작업 선점은 `TransformTaskMapper.claimPendingTasks()`에서 수행한다.

현재 PostgreSQL의 다음 기능을 사용한다.

- `FOR UPDATE SKIP LOCKED`
- `UPDATE ... RETURNING`

### 작업 선점

1. PENDING 상태의 작업을 조회한다.
2. 생성 시각과 작업 ID 순서로 정렬한다.
3. 다른 트랜잭션에서 잠근 행은 건너뛴다.
4. 선점한 작업을 RUNNING 상태로 변경한다.
5. 실행 시도 횟수를 증가시키고 변경된 작업을 반환한다.

이 과정은 하나의 원자적 DB 작업으로 처리된다.

### 서버 종료로 멈춘 작업

`InterruptedTaskRecoveryService`가 서버 시작 시 Quartz와 웹 서버보다 먼저 `RUNNING` 작업을 정리한다. 가공과 적재는 `PENDING`으로 되돌리고, External API 실행은 `FAILED`로 종료한다. 가공과 적재는 결과 저장과 성공 표시가 한 트랜잭션이므로 다시 처리해도 중복되지 않는다. 정리에 실패하면 오류 로그를 남기고 서버 시작은 계속한다.

같은 DB를 사용하는 서버가 한 대라는 전제이다. 서버를 여러 대로 늘리면 다른 서버가 처리 중인 작업까지 되돌리므로 이 방식을 바꿔야 한다.

### 중복 방지

- Transform 수동 작업 등록 시 동일 Raw Data와 규칙 버전의 기존 작업을 조회한다.
- 예약 가공 작업은 상태 조건이 포함된 부분 UNIQUE 인덱스로 중복 등록을 제한한다.
- 가공 결과는 작업 ID에 대한 UNIQUE 제약조건을 가진다.
- External API 재처리는 원본 실행 ID의 부분 UNIQUE 인덱스로 실행당 한 번만 저장한다.
- 같은 External API의 `RUNNING` 실행은 부분 UNIQUE 인덱스(`uq_external_api_exec_running`)로 하나만 저장한다. DB 장애로 종료 기록까지 실패하면 `RUNNING`이 남아 그 API를 실행할 수 없으며, 서버를 다시 시작하면 정리된다.

수동 작업의 사전 중복 조회만으로 모든 동시 등록 경쟁 상황이 방지되는 것은 아니다.

새로운 병렬 처리나 재시도 기능을 추가할 때는 애플리케이션 검증과 DB 제약조건을 함께 확인한다.

## 8. 인덱스 및 조회 성능

현재 주요 조회를 지원하기 위해 인덱스를 사용한다.

대표적인 인덱스:

- `idx_transform_task_pending`: PENDING 작업 선점
- `idx_transform_task_raw_data`: Raw Data별 가공 이력
- `uq_transform_task_scheduled`: 예약 가공 작업 중복 방지
- `idx_transform_rule_field_version_sort`: 규칙 버전별 필드 조회
- `idx_external_api_request_position`: 실행·조합·페이지별 요청 조회
- `uq_external_api_exec_source`: 재처리 원본 실행 관계 조회 및 같은 실행의 중복 재처리 방지

조회 성능 변경 시 다음을 고려한다.

- WHERE 조건과 인덱스 컬럼 순서
- 정렬 및 페이징 방식
- 데이터 증가에 따른 조회 비용
- JOIN 대상과 필터링 조건
- 실행계획 및 실제 처리 건수

인덱스는 기존 조회 패턴과 실행계획을 확인한 후 변경한다.

인덱스 추가만으로 모든 성능 문제가 해결된다고 가정하지 않는다.

## 9. DB 스키마 및 변경 관리

PostgreSQL 스키마 관련 SQL은 다음 경로에서 관리한다.

- `src/main/resources/db/postgresql/01_quartz.sql`
- `src/main/resources/db/postgresql/02_scheduler.sql`
- `src/main/resources/db/postgresql/03_security.sql`

### 스키마 변경

- 기존 데이터와 호환성을 고려한다.
- 컬럼 추가·변경 시 Service, DTO, Mapper에 미치는 영향을 확인한다.
- NOT NULL, UNIQUE, 외래키 및 CHECK 제약조건을 검토한다.
- 운영 중인 테이블의 삭제나 초기화 작업을 임의로 수행하지 않는다.
- 데이터 마이그레이션이 필요한 경우 별도 적용 절차를 검토한다.

현재 SQL 파일에는 초기 테이블 생성과 이후 기능 확장을 위한 ALTER 구문이 함께 포함되어 있다.

해당 파일들을 반복 실행 가능한 마이그레이션 스크립트라고 가정하지 않는다.

특히 `01_quartz.sql`에는 테이블 DROP 구문이 있으므로 기존 데이터가 있는 환경에서 재실행하지 않는다.

## 10. 변경 시 확인할 사항

DB 구조나 데이터 접근 로직을 변경할 때 다음을 확인한다.

- 기존 데이터 및 컬럼 타입과의 호환성
- 테이블 간 외래키 관계
- UNIQUE 및 CHECK 제약조건
- DTO와 MyBatis 매핑 일치 여부
- SQL 조회 결과와 정렬 순서
- 트랜잭션 범위 및 롤백 동작
- 동시성 제어와 중복 처리
- 기존 인덱스 및 실행계획 영향
- 실행·요청·가공 이력의 관계 유지
- 운영 DB 적용 및 마이그레이션 필요 여부

상세 업무 흐름은 각 도메인 문서에서 관리한다.

- Quartz: `docs/quartz.md`
- External API: `docs/external-api.md`
- Transform: `docs/transform.md`
- Security: `docs/security.md`

코드 작성 규칙과 일반적인 AI 작업 절차는 `AGENTS.md` 및 `docs/coding-conventions.md`를 따른다.

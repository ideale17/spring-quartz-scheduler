package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.InputStream;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;

import com.kji.scheduler.dto.ExternalApiCallHistorySearchDto;
import com.kji.scheduler.dto.ExternalApiCallHistorySummaryDto;
import com.kji.scheduler.dto.ExternalApiExecutionStatusDto;

class ExternalApiExecutionLogMapperTest {

	@Test
	void filtersExecutionHistoryByExactApiAndProcessedAt() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/ExternalApiExecutionLogMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}

		try (SqlSession session = new SqlSessionFactoryBuilder().build(configuration).openSession()) {
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_EXTERNAL_API (EXTERNAL_API_ID BIGINT PRIMARY KEY, API_NAME VARCHAR(50));
						CREATE TABLE SCHED_EXTERNAL_API_EXEC_LOG (
						    EXECUTION_ID VARCHAR(50) PRIMARY KEY, EXTERNAL_API_ID BIGINT, FIRE_INSTANCE_ID VARCHAR(50),
						    STATUS VARCHAR(20), ERROR_MESSAGE VARCHAR(100), RUN_MILLIS BIGINT,
						    STARTED_AT TIMESTAMP, FINISHED_AT TIMESTAMP,
						    REPROCESS_MODE VARCHAR(20), SOURCE_EXECUTION_ID VARCHAR(50)
						);
						CREATE TABLE SCHED_EXTERNAL_API_CALL_LOG (
						    EXECUTION_ID VARCHAR(50), REQUEST_SEQUENCE INT, RUN_MILLIS BIGINT
						);
						CREATE TABLE SCHED_EXTERNAL_API_REQUEST (
						    EXECUTION_ID VARCHAR(50), REQUEST_SEQUENCE INT, COMBINATION_NO INT
						);
						INSERT INTO SCHED_EXTERNAL_API_REQUEST VALUES ('E3', 1, 1), ('E3', 2, 1), ('E3', 3, 2), ('E4', 1, 1);
						INSERT INTO SCHED_EXTERNAL_API VALUES (1, 'tradeApi'), (2, 'tradeApiV2');
						INSERT INTO SCHED_EXTERNAL_API_EXEC_LOG VALUES
						    ('E1', 1, NULL, 'FAILED', 'Bad SQL', 10, '2026-11-30 23:59:00', '2026-12-01 00:01:00', NULL, NULL),
						    ('E2', 1, NULL, 'SUCCESS', NULL, 10, '2026-12-01 09:00:00', '2026-12-01 09:01:00', 'RESUME', 'E1'),
						    ('E3', 1, NULL, 'RUNNING', NULL, NULL, '2026-12-01 10:00:00', NULL, NULL, NULL),
						    ('E4', 2, NULL, 'FAILED', 'Timeout', 10, '2026-12-01 11:00:00', '2026-12-01 11:01:00', NULL, NULL),
						    ('E5', 1, NULL, 'FAILED', 'Late', 10, '2026-12-01 23:59:00', '2026-12-02 00:01:00', NULL, NULL);
						""");
			}

			ExternalApiExecutionLogMapper mapper = session.getMapper(ExternalApiExecutionLogMapper.class);
			ExternalApiCallHistorySearchDto search = new ExternalApiCallHistorySearchDto();
			search.setExternalApiId(1L);
			search.setStartDate(LocalDate.of(2026, 12, 1));
			search.setEndDateExclusive(LocalDate.of(2026, 12, 2));

			// 이름이 겹치는 다른 API는 제외하고, 처리 일시가 기간 안인 실행만 조회한다.
			assertThat(mapper.countExecutionHistory(search)).isEqualTo(3);
			assertThat(mapper.findExecutionHistory(search))
					.extracting(ExternalApiCallHistorySummaryDto::getExecutionId)
					.containsExactly("E3", "E2", "E1");

			// 전날 시작해 오늘 끝난 실패는 포함하고, 오늘 시작해 다음 날 끝난 실패는 제외한다.
			search.setStatus("FAILED");
			assertThat(mapper.countExecutionHistory(search)).isEqualTo(1);
			assertThat(mapper.findExecutionHistory(search))
					.extracting(ExternalApiCallHistorySummaryDto::getExecutionId)
					.containsExactly("E1");

			// 재처리 실행은 재처리 방식과 원본 실행을 함께 조회하고, 일반 실행은 null이다.
			search.setStatus("SUCCESS");
			ExternalApiCallHistorySummaryDto resumed = mapper.findExecutionHistory(search).get(0);
			assertThat(resumed.getReprocessMode()).isEqualTo("RESUME");
			assertThat(resumed.getSourceExecutionId()).isEqualTo("E1");

			search.setStatus("FAILED");
			assertThat(mapper.findExecutionHistory(search).get(0).getReprocessMode()).isNull();

			// 진행 상태는 지정한 실행만 조회하고, 요청 전인 실행의 요청 수는 0이다.
			assertThat(mapper.findExecutionStatuses(List.of("E3", "E5", "unknown")))
					.extracting(ExternalApiExecutionStatusDto::getExecutionId, ExternalApiExecutionStatusDto::getStatus,
							ExternalApiExecutionStatusDto::getRequestCount, ExternalApiExecutionStatusDto::getCombinationNo)
					.containsExactlyInAnyOrder(tuple("E3", "RUNNING", 3L, 2), tuple("E5", "FAILED", 0L, null));
		}
	}
}

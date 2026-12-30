package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.InputStream;
import java.sql.Statement;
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

import com.kji.scheduler.dto.ExternalApiCallAttemptPageDto;
import com.kji.scheduler.dto.ExternalApiCallAttemptSearchDto;
import com.kji.scheduler.dto.ExternalApiCallHistoryDto;

class ExternalApiCallLogMapperTest {

	@Test
	void pagesCallAttemptsAndFiltersFailures() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/ExternalApiCallLogMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}

		try (SqlSession session = new SqlSessionFactoryBuilder().build(configuration).openSession()) {
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_EXTERNAL_API (EXTERNAL_API_ID BIGINT PRIMARY KEY, API_NAME VARCHAR(50));
						CREATE TABLE SCHED_EXTERNAL_API_REQUEST (REQUEST_ID BIGINT PRIMARY KEY, COMBINATION_NO INT);
						CREATE TABLE SCHED_EXTERNAL_API_CALL_LOG (
						    API_CALL_LOG_ID BIGINT PRIMARY KEY, EXTERNAL_API_ID BIGINT, REQUEST_ID BIGINT,
						    EXECUTION_ID VARCHAR(50), FIRE_INSTANCE_ID VARCHAR(50), REQUEST_SEQUENCE INT, PAGE_NO INT,
						    ATTEMPT_NO INT, HTTP_STATUS INT, STARTED_AT TIMESTAMP, FINISHED_AT TIMESTAMP,
						    RUN_MILLIS BIGINT, STATUS VARCHAR(20), ERROR_MESSAGE VARCHAR(100), CREATED_AT TIMESTAMP
						);
						INSERT INTO SCHED_EXTERNAL_API VALUES (1, 'tradeApi');
						INSERT INTO SCHED_EXTERNAL_API_REQUEST VALUES (11, 1), (12, 2), (13, 3);
						INSERT INTO SCHED_EXTERNAL_API_CALL_LOG
						    (API_CALL_LOG_ID, EXTERNAL_API_ID, REQUEST_ID, EXECUTION_ID, REQUEST_SEQUENCE, ATTEMPT_NO, STATUS)
						VALUES
						    (1, 1, 11, 'E1', 1, 1, 'SUCCESS'),
						    (2, 1, 12, 'E1', 2, 1, 'FAILED'),
						    (3, 1, 12, 'E1', 2, 2, 'FAILED'),
						    (4, 1, 12, 'E1', 2, 3, 'SUCCESS'),
						    (5, 1, 13, 'E1', 3, 1, 'STARTED'),
						    (6, 1, NULL, 'E2', 1, 1, 'FAILED');
						""");
			}

			ExternalApiCallLogMapper mapper = session.getMapper(ExternalApiCallLogMapper.class);
			ExternalApiCallAttemptSearchDto search = new ExternalApiCallAttemptSearchDto();
			search.setExecutionId("E1");
			search.setSize(2);

			// 요청 순번과 시도 횟수 순서로 페이지를 나눈다.
			search.setPage(2);
			assertThat(mapper.findCallHistoryDetail(search))
					.extracting(ExternalApiCallHistoryDto::getRequestSequence, ExternalApiCallHistoryDto::getAttemptNo,
							ExternalApiCallHistoryDto::getCombinationNo)
					.containsExactly(tuple(2, 2, 2), tuple(2, 3, 2));

			search.setPage(3);
			assertThat(mapper.findCallHistoryDetail(search))
					.extracting(ExternalApiCallHistoryDto::getApiCallLogId)
					.containsExactly(5L);

			// 실패만 조회하면 성공과 진행 중인 호출, 다른 실행의 실패는 제외한다.
			search.setPage(1);
			search.setFailedOnly(true);
			assertThat(mapper.findCallHistoryDetail(search))
					.extracting(ExternalApiCallHistoryDto::getApiCallLogId)
					.containsExactly(2L, 3L);

			// 건수는 실행 전체를 기준으로 하고, 이력이 없는 실행은 0건이다.
			ExternalApiCallAttemptPageDto count = mapper.countCallHistoryDetail("E1");
			assertThat(count.getTotalCount()).isEqualTo(5);
			assertThat(count.getFailedCount()).isEqualTo(2);
			assertThat(mapper.countCallHistoryDetail("unknown").getTotalCount()).isZero();
		}
	}
}

package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.sql.Statement;
import java.time.LocalDate;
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

import com.kji.scheduler.dto.AnalysisLoadHistoryDto;
import com.kji.scheduler.dto.AnalysisLoadHistorySearchDto;

class AnalysisLoadHistoryMapperTest {

	@Test
	void listsLoadTasksOfEveryModelByProcessedAtWithApiModelAndStatusFilters() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/AnalysisLoadMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}

		try (SqlSession session = new SqlSessionFactoryBuilder().build(configuration).openSession()) {
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_EXTERNAL_API (EXTERNAL_API_ID BIGINT PRIMARY KEY, API_NAME VARCHAR(50));
						CREATE TABLE SCHED_COLLECT_RAW_DATA (RAW_DATA_ID BIGINT PRIMARY KEY, EXTERNAL_API_ID BIGINT);
						CREATE TABLE SCHED_ANALYSIS_MODEL (ANALYSIS_MODEL_ID BIGINT PRIMARY KEY, MODEL_NAME VARCHAR(50), CURRENT_VERSION INT);
						CREATE TABLE SCHED_ANALYSIS_MODEL_VERSION (
						    ANALYSIS_MODEL_VERSION_ID BIGINT PRIMARY KEY, ANALYSIS_MODEL_ID BIGINT, VERSION_NO INT,
						    TRANSFORM_RULE_VERSION_ID BIGINT
						);
						CREATE TABLE SCHED_TRANSFORM_TASK (
						    TRANSFORM_TASK_ID BIGINT PRIMARY KEY, ANALYSIS_MODEL_VERSION_ID BIGINT, AUTO_LOAD_STATUS VARCHAR(20)
						);
						CREATE TABLE SCHED_TRANSFORM_RESULT (TRANSFORM_RESULT_ID BIGINT PRIMARY KEY, TRANSFORM_TASK_ID BIGINT);
						CREATE TABLE SCHED_ANALYSIS_LOAD_SOURCE (
						    ANALYSIS_LOAD_SOURCE_ID BIGINT PRIMARY KEY, ANALYSIS_MODEL_VERSION_ID BIGINT, RAW_DATA_ID BIGINT,
						    TRANSFORM_RESULT_ID BIGINT, STATUS VARCHAR(20), LOADED_COUNT INT, ERROR_MESSAGE VARCHAR(100),
						    STARTED_AT TIMESTAMP, FINISHED_AT TIMESTAMP, CREATED_AT TIMESTAMP,
						    SCOPE_KEY VARCHAR(1000), REPLACED_AT TIMESTAMP, REPLACED_BY_LOAD_SOURCE_ID BIGINT
						);
						INSERT INTO SCHED_EXTERNAL_API VALUES (1, 'tradeApi'), (2, 'otherApi');
						INSERT INTO SCHED_COLLECT_RAW_DATA VALUES (10, 1), (11, 1), (20, 2);
						INSERT INTO SCHED_ANALYSIS_MODEL VALUES (5, 'Trade Model', 2), (6, 'Other Model', 1);
						INSERT INTO SCHED_ANALYSIS_MODEL_VERSION VALUES (51, 5, 1, 101), (52, 5, 2, 102), (61, 6, 1, 101);
						INSERT INTO SCHED_TRANSFORM_TASK VALUES (100, 52, 'REGISTERED'), (101, NULL, NULL);
						INSERT INTO SCHED_TRANSFORM_RESULT VALUES (1000, 100), (1001, 101);
						INSERT INTO SCHED_ANALYSIS_LOAD_SOURCE (
						    ANALYSIS_LOAD_SOURCE_ID, ANALYSIS_MODEL_VERSION_ID, RAW_DATA_ID, TRANSFORM_RESULT_ID, STATUS, LOADED_COUNT,
						    ERROR_MESSAGE, STARTED_AT, FINISHED_AT, CREATED_AT
						) VALUES
						    (1, 51, 10, 1001, 'FAILED', 0, 'Duplicate key', '2026-11-30 23:00:00', '2026-12-01 00:10:00', '2026-11-30 22:00:00'),
						    (2, 52, 10, 1000, 'SUCCESS', 3, NULL, '2026-12-01 09:00:00', '2026-12-01 09:01:00', '2026-12-01 08:00:00'),
						    (3, 61, 11, 1001, 'RUNNING', 0, NULL, '2026-12-01 10:00:00', NULL, '2026-12-01 07:00:00'),
						    (4, 52, 11, 1001, 'PENDING', 0, NULL, NULL, NULL, '2026-12-01 11:00:00'),
						    (5, 52, 20, 1001, 'FAILED', 0, 'Other API', '2026-12-01 12:00:00', '2026-12-01 12:01:00', '2026-12-01 12:00:00'),
						    (6, 52, 10, 1001, 'FAILED', 0, 'Tomorrow', '2026-12-01 23:59:00', '2026-12-02 00:01:00', '2026-12-01 23:59:00');
						""");
			}

			AnalysisLoadMapper mapper = session.getMapper(AnalysisLoadMapper.class);
			AnalysisLoadHistorySearchDto search = new AnalysisLoadHistorySearchDto();
			search.setExternalApiId(1L);
			search.setStartDate(LocalDate.of(2026, 12, 1));
			search.setEndDateExclusive(LocalDate.of(2026, 12, 2));

			// 모든 모델의 작업을 처리 일시 기준으로 조회하고 다른 API 작업은 제외한다.
			assertThat(mapper.countAnalysisLoadHistory(search)).isEqualTo(4);
			assertThat(mapper.findAnalysisLoadHistory(search))
					.extracting(AnalysisLoadHistoryDto::getAnalysisLoadSourceId)
					.containsExactly(4L, 3L, 2L, 1L);

			search.setStatus("SUCCESS");
			assertThat(mapper.findAnalysisLoadHistory(search)).singleElement().satisfies(item -> {
				assertThat(item.getModelName()).isEqualTo("Trade Model");
				assertThat(item.getModelVersionNo()).isEqualTo(2);
				assertThat(item.getLoadMode()).isEqualTo("AUTO");
				assertThat(item.getLoadedCount()).isEqualTo(3);
			});

			// 전날 등록·시작해 오늘 끝난 실패는 포함하고, 다음 날 끝난 실패는 제외한다.
			search.setStatus("FAILED");
			assertThat(mapper.countAnalysisLoadHistory(search)).isEqualTo(1);
			assertThat(mapper.findAnalysisLoadHistory(search)).singleElement().satisfies(item -> {
				assertThat(item.getAnalysisLoadSourceId()).isEqualTo(1L);
				assertThat(item.getErrorMessage()).isEqualTo("Duplicate key");
				assertThat(item.getModelVersionNo()).isEqualTo(1);
				assertThat(item.getCurrentModelVersionNo()).isEqualTo(2);
				assertThat(item.getRetryModelVersionNo()).isEqualTo(1);
				assertThat(item.getReloadedYn()).isEqualTo("Y");
				assertThat(item.getLoadMode()).isEqualTo("MANUAL");
			});

			// 최신 모델이 같은 가공 규칙 버전을 쓰면 최신 모델 버전으로 재적재한다.
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("UPDATE SCHED_ANALYSIS_MODEL_VERSION SET TRANSFORM_RULE_VERSION_ID = 101 WHERE ANALYSIS_MODEL_VERSION_ID = 52");
			}
			session.clearCache();
			assertThat(mapper.findAnalysisLoadHistory(search)).singleElement()
					.extracting(AnalysisLoadHistoryDto::getRetryModelVersionNo).isEqualTo(2);

			// 같은 원본의 다른 적재 작업이 없는 실패 건은 재적재할 수 있다.
			search.setExternalApiId(2L);
			assertThat(mapper.findAnalysisLoadHistory(search)).singleElement()
					.extracting(AnalysisLoadHistoryDto::getReloadedYn).isEqualTo("N");
			search.setExternalApiId(1L);

			search.setStatus(null);
			search.setAnalysisModelId(6L);
			assertThat(mapper.findAnalysisLoadHistory(search))
					.extracting(AnalysisLoadHistoryDto::getAnalysisLoadSourceId)
					.containsExactly(3L);
		}
	}
}

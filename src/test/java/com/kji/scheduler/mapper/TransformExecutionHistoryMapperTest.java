package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.sql.Statement;
import java.time.LocalDateTime;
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

import com.kji.scheduler.dto.TransformExecutionHistoryDto;
import com.kji.scheduler.dto.TransformExecutionHistorySearchDto;

class TransformExecutionHistoryMapperTest {

	@Test
	void ordersByTransformActivityAndAppliesTheSameFiltersToCountAndPage() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/TransformTaskMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}

		try (SqlSession session = new SqlSessionFactoryBuilder().build(configuration).openSession()) {
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_EXTERNAL_API (EXTERNAL_API_ID BIGINT PRIMARY KEY, API_NAME VARCHAR(50));
						CREATE TABLE SCHED_COLLECT_RAW_DATA (RAW_DATA_ID BIGINT PRIMARY KEY, EXTERNAL_API_ID BIGINT);
						CREATE TABLE SCHED_TRANSFORM_RULE (TRANSFORM_RULE_ID BIGINT PRIMARY KEY, RULE_NAME VARCHAR(50));
						CREATE TABLE SCHED_TRANSFORM_RULE_VERSION (
						    TRANSFORM_RULE_VERSION_ID BIGINT PRIMARY KEY, TRANSFORM_RULE_ID BIGINT, VERSION_NO INT
						);
						CREATE TABLE SCHED_TRANSFORM_TASK (
						    TRANSFORM_TASK_ID BIGINT PRIMARY KEY, RAW_DATA_ID BIGINT, TRANSFORM_RULE_VERSION_ID BIGINT,
						    STATUS VARCHAR(20), ERROR_MESSAGE VARCHAR(100), CREATED_AT TIMESTAMP, STARTED_AT TIMESTAMP,
						    FINISHED_AT TIMESTAMP, UPDATED_AT TIMESTAMP
						);
						INSERT INTO SCHED_EXTERNAL_API VALUES (1, 'API One'), (2, 'API Two');
						INSERT INTO SCHED_COLLECT_RAW_DATA VALUES (10, 1), (20, 2);
						INSERT INTO SCHED_TRANSFORM_RULE VALUES (11, 'Rule');
						INSERT INTO SCHED_TRANSFORM_RULE_VERSION VALUES (101, 11, 1), (102, 11, 2);
						INSERT INTO SCHED_TRANSFORM_TASK VALUES
						    (1, 10, 102, 'SUCCESS', NULL, '2026-12-01 08:00:00', '2026-12-01 08:30:00', '2026-12-01 09:00:00', '2026-12-01 12:00:00'),
						    (2, 10, 101, 'FAILED', 'Missing field', '2026-12-01 07:00:00', '2026-12-01 09:30:00', '2026-12-01 10:00:00', '2026-12-01 10:00:00'),
						    (3, 20, 101, 'RUNNING', NULL, '2026-12-01 08:00:00', '2026-12-01 10:00:00', NULL, '2026-12-01 10:00:00'),
						    (4, 20, 101, 'PENDING', NULL, '2026-12-01 11:00:00', NULL, NULL, '2026-12-01 11:00:00');
						""");
			}

			TransformTaskMapper mapper = session.getMapper(TransformTaskMapper.class);
			TransformExecutionHistorySearchDto search = new TransformExecutionHistorySearchDto();
			search.setSize(2);
			assertThat(mapper.countTransformExecutionHistory(search)).isEqualTo(4);
			assertThat(mapper.findTransformExecutionHistory(search))
					.extracting(TransformExecutionHistoryDto::getTransformTaskId).containsExactly(4L, 3L);

			search.setPage(2);
			assertThat(mapper.findTransformExecutionHistory(search))
					.extracting(TransformExecutionHistoryDto::getTransformTaskId).containsExactly(2L, 1L);

			search.setPage(1);
			search.setStatus("FAILED");
			search.setExternalApiId(1L);
			search.setRawDataId(10L);
			List<TransformExecutionHistoryDto> failed = mapper.findTransformExecutionHistory(search);
			assertThat(mapper.countTransformExecutionHistory(search)).isEqualTo(1);
			assertThat(failed).singleElement().satisfies(history -> {
				assertThat(history.getErrorMessage()).isEqualTo("Missing field");
				assertThat(history.getVersionNo()).isEqualTo(1);
				assertThat(history.getActivityAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 10, 0));
			});

			search.setExternalApiId(2L);
			assertThat(mapper.findTransformExecutionHistory(search)).isEmpty();
			assertThat(mapper.countTransformExecutionHistory(search)).isZero();
		}
	}
}

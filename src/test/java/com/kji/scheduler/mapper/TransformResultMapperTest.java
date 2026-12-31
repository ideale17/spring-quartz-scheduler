package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.sql.Statement;
import java.time.LocalDateTime;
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

import com.kji.scheduler.dto.TransformResultListDto;
import com.kji.scheduler.dto.TransformResultSearchDto;

class TransformResultMapperTest {

	@Test
	void listsEveryTransformTaskByProcessedAtAndAppliesStatusAndPeriodToCount() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/TransformResultMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}

		try (SqlSession session = new SqlSessionFactoryBuilder().build(configuration).openSession()) {
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_EXTERNAL_API (EXTERNAL_API_ID BIGINT PRIMARY KEY, API_NAME VARCHAR(50));
						CREATE TABLE SCHED_COLLECT_RAW_DATA (RAW_DATA_ID BIGINT PRIMARY KEY, EXTERNAL_API_ID BIGINT);
						CREATE TABLE SCHED_TRANSFORM_RULE (TRANSFORM_RULE_ID BIGINT PRIMARY KEY, RULE_NAME VARCHAR(50), CURRENT_VERSION INT);
						CREATE TABLE SCHED_TRANSFORM_RULE_VERSION (
						    TRANSFORM_RULE_VERSION_ID BIGINT PRIMARY KEY, TRANSFORM_RULE_ID BIGINT, VERSION_NO INT,
						    DATA_FORMAT VARCHAR(10)
						);
						CREATE TABLE SCHED_TRANSFORM_TASK (
						    TRANSFORM_TASK_ID BIGINT PRIMARY KEY, RAW_DATA_ID BIGINT, TRANSFORM_RULE_VERSION_ID BIGINT,
						    REQUEST_TYPE VARCHAR(20), STATUS VARCHAR(20), ERROR_MESSAGE VARCHAR(100),
						    CREATED_AT TIMESTAMP, STARTED_AT TIMESTAMP, FINISHED_AT TIMESTAMP
						);
						CREATE TABLE SCHED_TRANSFORM_RESULT (
						    TRANSFORM_RESULT_ID BIGINT PRIMARY KEY, TRANSFORM_TASK_ID BIGINT, CREATED_AT TIMESTAMP
						);
						INSERT INTO SCHED_EXTERNAL_API VALUES (1, 'API One'), (2, 'API Two');
						INSERT INTO SCHED_COLLECT_RAW_DATA VALUES (10, 1), (20, 2);
						INSERT INTO SCHED_TRANSFORM_RULE VALUES (11, 'Rule', 2);
						INSERT INTO SCHED_TRANSFORM_RULE_VERSION VALUES (101, 11, 1, 'XML'), (102, 11, 2, 'XML');
						INSERT INTO SCHED_TRANSFORM_TASK VALUES
						    (1, 10, 101, 'MANUAL', 'FAILED', 'Missing field', '2026-11-30 23:00:00', '2026-12-01 08:00:00', '2026-12-01 08:10:00'),
						    (2, 10, 102, 'MANUAL', 'SUCCESS', NULL, '2026-12-01 09:00:00', '2026-12-01 09:00:00', '2026-12-01 09:05:00'),
						    (3, 20, 102, 'SCHEDULED', 'RUNNING', NULL, '2026-12-01 07:00:00', '2026-12-01 10:00:00', NULL),
						    (4, 20, 102, 'SCHEDULED', 'PENDING', NULL, '2026-12-01 11:00:00', NULL, NULL),
						    (5, 20, 101, 'SCHEDULED', 'FAILED', 'Parse error', '2026-12-02 01:00:00', '2026-12-02 01:00:00', '2026-12-02 01:00:01');
						INSERT INTO SCHED_TRANSFORM_RESULT VALUES (900, 2, '2026-12-01 09:05:00');
						""");
			}

			TransformResultMapper mapper = session.getMapper(TransformResultMapper.class);
			TransformResultSearchDto search = new TransformResultSearchDto();
			LocalDateTime startAt = LocalDateTime.of(2026, 12, 1, 0, 0);
			LocalDateTime endAt = LocalDateTime.of(2026, 12, 2, 0, 0);

			// 결과가 없는 작업도 포함하고, 처리 일시 기준으로 기간과 정렬을 적용한다.
			assertThat(mapper.countTransformResult(search, startAt, endAt)).isEqualTo(4);
			assertThat(mapper.findTransformResultList(search, startAt, endAt))
					.extracting(TransformResultListDto::getTransformTaskId)
					.containsExactly(4L, 3L, 2L, 1L);

			search.setStatus("ALL");
			assertThat(mapper.countTransformResult(search, null, null)).isEqualTo(5);

			search.setStatus("SUCCESS");
			assertThat(mapper.findTransformResultList(search, startAt, endAt)).singleElement().satisfies(item -> {
				assertThat(item.getTransformResultId()).isEqualTo(900L);
				assertThat(item.getRequestType()).isEqualTo("MANUAL");
				assertThat(item.getProcessedAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 9, 5));
			});

			// 등록 일시가 기간 밖이어도 종료 일시가 기간 안이면 조회한다.
			search.setStatus("FAILED");
			assertThat(mapper.countTransformResult(search, startAt, endAt)).isEqualTo(1);
			assertThat(mapper.findTransformResultList(search, startAt, endAt)).singleElement().satisfies(item -> {
				assertThat(item.getTransformTaskId()).isEqualTo(1L);
				assertThat(item.getTransformResultId()).isNull();
				assertThat(item.getErrorMessage()).isEqualTo("Missing field");
				assertThat(item.getVersionNo()).isEqualTo(1);
				assertThat(item.getCurrentVersionNo()).isEqualTo(2);
			});

			// 현재 버전 작업이 모두 실패했으면 재가공할 수 있고, 대기 이상이면 이미 재가공한 건이다.
			assertThat(mapper.findTransformResultList(search, null, null))
					.extracting(TransformResultListDto::getReprocessedYn).containsExactly("Y", "Y");
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("UPDATE SCHED_TRANSFORM_TASK SET STATUS = 'FAILED' WHERE TRANSFORM_TASK_ID = 2");
			}
			session.clearCache();
			search.setExternalApiId(1L);
			assertThat(mapper.findTransformResultList(search, null, null))
					.extracting(TransformResultListDto::getReprocessedYn).containsExactly("N", "N");

			search.setExternalApiId(2L);
			assertThat(mapper.findTransformResultList(search, startAt, endAt)).isEmpty();
			assertThat(mapper.countTransformResult(search, startAt, endAt)).isZero();
		}
	}
}

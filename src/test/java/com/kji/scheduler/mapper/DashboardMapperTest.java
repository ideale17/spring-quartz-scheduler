package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.sql.Connection;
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
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.kji.scheduler.dto.DashboardFailureSummaryDto;
import com.kji.scheduler.dto.DashboardPipelineSummaryDto;
import com.kji.scheduler.dto.JobInfoDto;
import com.kji.scheduler.dto.RecentFailureDto;

class DashboardMapperTest {

	private static final LocalDateTime QUERIED_AT = LocalDateTime.of(2026, 11, 30, 0, 30);
	private SqlSessionFactory sessionFactory;

	@BeforeEach
	void configureMapper() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/DashboardMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}
		sessionFactory = new SqlSessionFactoryBuilder().build(configuration);
	}

	@Test
	void summarizesEachStageFromStartOfDayUntilQueriedAt() throws Exception {
		try (SqlSession session = sessionFactory.openSession()) {
			Connection connection = session.getConnection();
			try (Statement statement = connection.createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_COLLECT_RAW_DATA (
						    RAW_DATA_ID BIGINT PRIMARY KEY, EXTERNAL_API_ID BIGINT, COLLECTED_AT TIMESTAMP
						);
						CREATE TABLE SCHED_EXTERNAL_API_EXEC_LOG (
						    EXTERNAL_API_ID BIGINT, STATUS VARCHAR(20), STARTED_AT TIMESTAMP, FINISHED_AT TIMESTAMP
						);
						CREATE TABLE SCHED_TRANSFORM_TASK (
						    TRANSFORM_TASK_ID BIGINT PRIMARY KEY, RAW_DATA_ID BIGINT, STATUS VARCHAR(20),
						    CREATED_AT TIMESTAMP, FINISHED_AT TIMESTAMP
						);
						CREATE TABLE SCHED_TRANSFORM_RESULT (
						    TRANSFORM_RESULT_ID BIGINT PRIMARY KEY, TRANSFORM_TASK_ID BIGINT
						);
						CREATE TABLE SCHED_ANALYSIS_LOAD_SOURCE (
						    RAW_DATA_ID BIGINT, STATUS VARCHAR(20), CREATED_AT TIMESTAMP, FINISHED_AT TIMESTAMP
						);
						CREATE TABLE SCHED_AUTO_TASK_REGISTRATION (
						    REGISTRATION_TYPE VARCHAR(20), TRANSFORM_RESULT_ID BIGINT, STATUS VARCHAR(20), UPDATED_AT TIMESTAMP
						);
						INSERT INTO SCHED_COLLECT_RAW_DATA VALUES
						    (1, 1, '2026-11-29 23:45:00'), (2, 1, '2026-11-30 00:05:00'), (3, 2, '2026-11-30 00:05:00'),
						    (4, 1, '2026-11-30 00:30:00');
						INSERT INTO SCHED_EXTERNAL_API_EXEC_LOG VALUES
						    (1, 'FAILED', '2026-11-29 23:49:00', '2026-11-29 23:50:00'),
						    (1, 'SUCCESS', '2026-11-29 23:59:00', '2026-11-30 00:10:00'),
						    (1, 'RUNNING', '2026-11-30 00:25:00', NULL),
						    (1, 'RUNNING', '2026-11-29 23:58:00', NULL),
						    (2, 'FAILED', '2026-11-30 00:09:00', '2026-11-30 00:10:00');
						INSERT INTO SCHED_TRANSFORM_TASK VALUES
						    (1, 1, 'SUCCESS', '2026-11-29 23:45:00', '2026-11-29 23:50:00'),
						    (2, 1, 'SUCCESS', '2026-11-29 23:46:00', '2026-11-30 00:05:00'),
						    (3, 2, 'FAILED', '2026-11-30 00:05:00', '2026-11-30 00:16:00'),
						    (4, 2, 'PENDING', '2026-11-30 00:06:00', NULL),
						    (5, 3, 'PENDING', '2026-11-30 00:07:00', NULL);
						INSERT INTO SCHED_TRANSFORM_RESULT VALUES (100, 1), (101, 2), (102, 5);
						INSERT INTO SCHED_ANALYSIS_LOAD_SOURCE VALUES
						    (1, 'SUCCESS', '2026-11-29 23:55:00', '2026-11-30 00:02:00'),
						    (2, 'FAILED', '2026-11-30 00:10:00', '2026-11-30 00:12:00'),
						    (2, 'PENDING', '2026-11-30 00:20:00', NULL),
						    (3, 'PENDING', '2026-11-30 00:20:00', NULL);
						INSERT INTO SCHED_AUTO_TASK_REGISTRATION VALUES
						    ('LOAD', 100, 'FAILED', '2026-11-30 00:15:00'),
						    ('LOAD', 101, 'PENDING', '2026-11-30 00:15:00'),
						    ('LOAD', 101, 'FAILED', '2026-11-29 23:59:00'),
						    ('LOAD', 102, 'FAILED', '2026-11-30 00:20:00'),
						    ('TRANSFORM', NULL, 'FAILED', '2026-11-30 00:15:00');
						""");
			}

			DashboardMapper mapper = session.getMapper(DashboardMapper.class);
			LocalDateTime todayStart = QUERIED_AT.toLocalDate().atStartOfDay();
			DashboardPipelineSummaryDto summary = mapper.findPipelineSummary(1L, todayStart, QUERIED_AT);
			assertThat(summary.getCollectedCount()).isEqualTo(1);
			assertThat(summary.getApiExecutionCount()).isEqualTo(2);
			assertThat(summary.getApiSuccessCount()).isEqualTo(1);
			assertThat(summary.getApiFailedCount()).isZero();
			assertThat(summary.getPendingTransformCount()).isEqualTo(1);
			assertThat(summary.getTransformCreatedCount()).isEqualTo(2);
			assertThat(summary.getTransformSuccessCount()).isEqualTo(1);
			assertThat(summary.getTransformFailedCount()).isEqualTo(1);
			assertThat(summary.getPendingLoadCount()).isEqualTo(1);
			assertThat(summary.getLoadCreatedCount()).isEqualTo(2);
			assertThat(summary.getLoadSuccessCount()).isEqualTo(1);
			assertThat(summary.getLoadFailedCount()).isEqualTo(1);
			assertThat(summary.getAutoLoadRegistrationFailedCount()).isEqualTo(1);

			DashboardPipelineSummaryDto all = mapper.findPipelineSummary(null, todayStart, QUERIED_AT);
			assertThat(all.getCollectedCount()).isEqualTo(2);
			assertThat(all.getApiExecutionCount()).isEqualTo(3);
			assertThat(all.getApiFailedCount()).isEqualTo(1);
			assertThat(all.getPendingTransformCount()).isEqualTo(2);
			assertThat(all.getTransformCreatedCount()).isEqualTo(3);
			assertThat(all.getPendingLoadCount()).isEqualTo(2);
			assertThat(all.getAutoLoadRegistrationFailedCount()).isEqualTo(2);
			assertThat(mapper.findPipelineSummary(99L, todayStart, QUERIED_AT))
					.isEqualTo(new DashboardPipelineSummaryDto());

			try (Statement statement = connection.createStatement()) {
				statement.execute("""
						UPDATE SCHED_ANALYSIS_LOAD_SOURCE
						   SET STATUS = 'PENDING', FINISHED_AT = NULL
						 WHERE STATUS = 'FAILED';
						""");
			}
			session.clearCache();

			DashboardPipelineSummaryDto retried = mapper.findPipelineSummary(1L, todayStart, QUERIED_AT);
			assertThat(retried.getPendingLoadCount()).isEqualTo(2);
			assertThat(retried.getLoadFailedCount()).isZero();
			assertThat(retried.getLoadCreatedCount()).isEqualTo(2);
		}
	}

	@Test
	void summarizesFailuresByStageWithinQueriedRange() throws Exception {
		try (SqlSession session = sessionFactory.openSession()) {
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_EXTERNAL_API (
						    EXTERNAL_API_ID BIGINT PRIMARY KEY, API_NAME VARCHAR(100)
						);
						CREATE TABLE SCHED_EXTERNAL_API_EXEC_LOG (
						    EXECUTION_ID VARCHAR(36), EXTERNAL_API_ID BIGINT, STATUS VARCHAR(20),
						    FINISHED_AT TIMESTAMP, ERROR_MESSAGE VARCHAR(2000)
						);
						CREATE TABLE SCHED_TRANSFORM_TASK (
						    TRANSFORM_TASK_ID BIGINT PRIMARY KEY, STATUS VARCHAR(20), FINISHED_AT TIMESTAMP,
						    ERROR_MESSAGE VARCHAR(2000)
						);
						CREATE TABLE SCHED_ANALYSIS_LOAD_SOURCE (
						    ANALYSIS_LOAD_SOURCE_ID BIGINT PRIMARY KEY, STATUS VARCHAR(20), FINISHED_AT TIMESTAMP,
						    ERROR_MESSAGE VARCHAR(2000)
						);
						CREATE TABLE SCHED_AUTO_TASK_REGISTRATION (
						    REGISTRATION_ID BIGINT PRIMARY KEY, REGISTRATION_TYPE VARCHAR(20), STATUS VARCHAR(20),
						    UPDATED_AT TIMESTAMP, ERROR_MESSAGE VARCHAR(2000)
						);
						INSERT INTO SCHED_EXTERNAL_API VALUES (1, '아파트매매_서울'), (2, '아파트매매_경기');
						INSERT INTO SCHED_EXTERNAL_API_EXEC_LOG VALUES
						    ('a', 1, 'FAILED', '2026-11-30 00:05:00', 'HTTP 500'),
						    ('b', 2, 'FAILED', '2026-11-30 00:20:00', 'HTTP 429'),
						    ('c', 1, 'FAILED', '2026-11-30 00:30:00', '조회 끝 시각이라 제외'),
						    ('d', 1, 'SUCCESS', '2026-11-30 00:25:00', NULL);
						INSERT INTO SCHED_TRANSFORM_TASK VALUES
						    (1, 'FAILED', '2026-11-29 23:59:59', '조회 시작 전이라 제외'),
						    (2, 'FAILED', '2026-11-30 00:10:00', '반복 경로 없음'),
						    (3, 'FAILED', '2026-11-30 00:10:00', '같은 시각이면 식별자가 큰 건'),
						    (4, 'PENDING', NULL, NULL);
						INSERT INTO SCHED_ANALYSIS_LOAD_SOURCE VALUES
						    (1, 'SUCCESS', '2026-11-30 00:10:00', NULL);
						INSERT INTO SCHED_AUTO_TASK_REGISTRATION VALUES
						    (1, 'TRANSFORM', 'FAILED', '2026-11-30 00:01:00', '가공 규칙 없음'),
						    (2, 'LOAD', 'FAILED', '2026-11-30 00:02:00', '모델 없음'),
						    (3, 'LOAD', 'FAILED', '2026-11-30 00:03:00', '모델 버전 없음'),
						    (4, 'LOAD', 'PENDING', '2026-11-30 00:04:00', NULL);
						""");
			}

			List<DashboardFailureSummaryDto> failures = session.getMapper(DashboardMapper.class)
					.findFailureSummary(QUERIED_AT.minusMinutes(30), QUERIED_AT);

			assertThat(failures).extracting(DashboardFailureSummaryDto::getStage)
					.containsExactly("COLLECT", "TRANSFORM", "AUTO_TRANSFORM", "AUTO_LOAD");
			assertThat(failures.get(0)).satisfies(collect -> {
				assertThat(collect.getFailedCount()).isEqualTo(2);
				assertThat(collect.getLatestErrorMessage()).isEqualTo("HTTP 429");
				assertThat(collect.getLatestTargetName()).isEqualTo("아파트매매_경기");
			});
			assertThat(failures.get(1)).satisfies(transform -> {
				assertThat(transform.getFailedCount()).isEqualTo(2);
				assertThat(transform.getLatestErrorMessage()).isEqualTo("같은 시각이면 식별자가 큰 건");
				assertThat(transform.getLatestTargetName()).isNull();
			});
			assertThat(failures.get(2).getFailedCount()).isEqualTo(1);
			assertThat(failures.get(3)).satisfies(load -> {
				assertThat(load.getFailedCount()).isEqualTo(2);
				assertThat(load.getLatestErrorMessage()).isEqualTo("모델 버전 없음");
			});
		}
	}

	@Test
	void listsRecentFailuresAcrossStagesNewestFirst() throws Exception {
		try (SqlSession session = sessionFactory.openSession()) {
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_EXTERNAL_API (
						    EXTERNAL_API_ID BIGINT PRIMARY KEY, API_NAME VARCHAR(100)
						);
						CREATE TABLE SCHED_EXTERNAL_API_EXEC_LOG (
						    EXECUTION_ID VARCHAR(36), EXTERNAL_API_ID BIGINT, STATUS VARCHAR(20),
						    FINISHED_AT TIMESTAMP, ERROR_MESSAGE VARCHAR(2000)
						);
						CREATE TABLE SCHED_TRANSFORM_TASK (
						    TRANSFORM_TASK_ID BIGINT PRIMARY KEY, STATUS VARCHAR(20), FINISHED_AT TIMESTAMP,
						    ERROR_MESSAGE VARCHAR(2000)
						);
						CREATE TABLE SCHED_ANALYSIS_LOAD_SOURCE (
						    ANALYSIS_LOAD_SOURCE_ID BIGINT PRIMARY KEY, STATUS VARCHAR(20), FINISHED_AT TIMESTAMP,
						    ERROR_MESSAGE VARCHAR(2000)
						);
						CREATE TABLE SCHED_AUTO_TASK_REGISTRATION (
						    REGISTRATION_ID BIGINT PRIMARY KEY, REGISTRATION_TYPE VARCHAR(20), STATUS VARCHAR(20),
						    UPDATED_AT TIMESTAMP, ERROR_MESSAGE VARCHAR(2000)
						);
						INSERT INTO SCHED_EXTERNAL_API VALUES (1, '아파트매매_서울');
						INSERT INTO SCHED_EXTERNAL_API_EXEC_LOG VALUES
						    ('a', 1, 'FAILED', '2026-11-30 00:20:00', 'HTTP 429'),
						    ('b', 1, 'SUCCESS', '2026-11-30 00:29:00', NULL);
						INSERT INTO SCHED_TRANSFORM_TASK VALUES
						    (1, 'FAILED', '2026-11-30 00:10:00', '가공 오류 1'),
						    (2, 'FAILED', '2026-11-30 00:25:00', '가공 오류 2'),
						    (3, 'FAILED', '2026-11-30 00:01:00', '가공 오류 3'),
						    (4, 'PENDING', NULL, NULL);
						INSERT INTO SCHED_ANALYSIS_LOAD_SOURCE VALUES
						    (1, 'FAILED', '2026-11-30 00:15:00', '적재 오류');
						INSERT INTO SCHED_AUTO_TASK_REGISTRATION VALUES
						    (1, 'LOAD', 'FAILED', '2026-11-30 00:05:00', '모델 없음'),
						    (2, 'TRANSFORM', 'PENDING', '2026-11-30 00:28:00', NULL);
						""");
			}

			List<RecentFailureDto> failures = session.getMapper(DashboardMapper.class).findRecentFailures(4);

			assertThat(failures).extracting(RecentFailureDto::getStage)
					.containsExactly("TRANSFORM", "COLLECT", "LOAD", "TRANSFORM");
			assertThat(failures.get(0).getFailedAt()).isEqualTo(QUERIED_AT.minusMinutes(5));
			assertThat(failures.get(0).getErrorMessage()).isEqualTo("가공 오류 2");
			assertThat(failures.get(1).getTargetName()).isEqualTo("아파트매매_서울");
			assertThat(failures.get(1).getErrorMessage()).isEqualTo("HTTP 429");

			assertThat(session.getMapper(DashboardMapper.class).findRecentFailures(10))
					.hasSize(6)
					.last()
					.satisfies(oldest -> assertThat(oldest.getErrorMessage()).isEqualTo("가공 오류 3"));
		}
	}

	@Test
	void looksUpLatestExecutionByJobNameAndGroup() throws Exception {
		try (SqlSession session = sessionFactory.openSession()) {
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_EXEC_LOG (
						    LOG_ID BIGINT PRIMARY KEY, JOB_NAME VARCHAR(100), JOB_GROUP VARCHAR(100),
						    ACTUAL_FIRE_TIME TIMESTAMP, STATUS VARCHAR(20)
						);
						INSERT INTO SCHED_EXEC_LOG VALUES
						    (1, 'worker', 'SYSTEM', '2026-11-30 00:05:00', 'SUCCESS'),
						    (2, 'worker', 'SYSTEM', '2026-11-30 00:05:00', 'FAILED'),
						    (3, 'worker', 'DEFAULT', '2026-11-30 00:10:00', 'RUNNING');
						""");
			}

			JobInfoDto job = new JobInfoDto();
			job.setJobName("worker");
			job.setJobGroup("SYSTEM");
			assertThat(session.getMapper(DashboardMapper.class).findLatestJobExecutions(List.of(job)))
					.singleElement()
					.satisfies(execution -> {
						assertThat(execution.getLastFireTime()).isEqualTo(QUERIED_AT.minusMinutes(25));
						assertThat(execution.getLastExecutionStatus()).isEqualTo("FAILED");
					});
		}
	}
}

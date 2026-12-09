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

import com.kji.scheduler.dto.DashboardPipelineSummaryDto;
import com.kji.scheduler.dto.JobInfoDto;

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

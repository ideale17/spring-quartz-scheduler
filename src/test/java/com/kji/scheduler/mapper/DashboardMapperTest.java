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
	void summarizesRegistrationProgressEvenWhenPendingCountStaysTheSame() throws Exception {
		try (SqlSession session = sessionFactory.openSession()) {
			Connection connection = session.getConnection();
			try (Statement statement = connection.createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_COLLECT_RAW_DATA (
						    RAW_DATA_ID BIGINT PRIMARY KEY, EXTERNAL_API_ID BIGINT, COLLECTED_AT TIMESTAMP
						);
						CREATE TABLE SCHED_EXTERNAL_API_EXEC_LOG (
						    EXTERNAL_API_ID BIGINT, STATUS VARCHAR(20), FINISHED_AT TIMESTAMP
						);
						CREATE TABLE SCHED_TRANSFORM_TASK (
						    RAW_DATA_ID BIGINT, ANALYSIS_MODEL_VERSION_ID BIGINT, STATUS VARCHAR(20),
						    AUTO_LOAD_STATUS VARCHAR(20), CREATED_AT TIMESTAMP, FINISHED_AT TIMESTAMP, UPDATED_AT TIMESTAMP
						);
						CREATE TABLE SCHED_ANALYSIS_LOAD_SOURCE (
						    RAW_DATA_ID BIGINT, STATUS VARCHAR(20), CREATED_AT TIMESTAMP, FINISHED_AT TIMESTAMP
						);
						INSERT INTO SCHED_COLLECT_RAW_DATA VALUES
						    (1, 1, '2026-11-29 23:45:00'), (2, 1, '2026-11-30 00:05:00'), (3, 2, '2026-11-30 00:05:00'),
						    (4, 1, '2026-11-30 00:30:00');
						INSERT INTO SCHED_EXTERNAL_API_EXEC_LOG VALUES
						    (1, 'SUCCESS', '2026-11-30 00:10:00'), (2, 'FAILED', '2026-11-30 00:10:00');
						INSERT INTO SCHED_TRANSFORM_TASK VALUES
						    (1, 10, 'SUCCESS', 'PENDING', '2026-11-29 23:45:00', '2026-11-29 23:50:00', '2026-11-29 23:50:00'),
						    (2, 10, 'RUNNING', NULL, '2026-11-30 00:05:00', NULL, '2026-11-30 00:05:00'),
						    (1, 10, 'SUCCESS', 'ALREADY_REGISTERED', '2026-11-29 23:46:00', '2026-11-30 00:05:00', '2026-11-30 00:15:00'),
						    (2, 11, 'SUCCESS', 'FAILED', '2026-11-30 00:05:00', '2026-11-30 00:16:00', '2026-11-30 00:20:00'),
						    (2, NULL, 'PENDING', NULL, '2026-11-30 00:06:00', NULL, '2026-11-30 00:06:00'),
						    (3, NULL, 'PENDING', NULL, '2026-11-30 00:07:00', NULL, '2026-11-30 00:07:00');
						INSERT INTO SCHED_ANALYSIS_LOAD_SOURCE VALUES
						    (3, 'PENDING', '2026-11-30 00:20:00', NULL);
						""");
			}

			DashboardMapper mapper = session.getMapper(DashboardMapper.class);
			LocalDateTime todayStart = QUERIED_AT.toLocalDate().atStartOfDay();
			LocalDateTime recentStart = QUERIED_AT.minusHours(1);
			DashboardPipelineSummaryDto before = mapper.findPipelineSummary(1L, todayStart, recentStart, QUERIED_AT);
			assertThat(before.getPendingAutoLoadCount()).isEqualTo(1);
			assertThat(before.getRecentAutoLoadRegisteredCount()).isZero();

			try (Statement statement = connection.createStatement()) {
				statement.execute("""
						UPDATE SCHED_TRANSFORM_TASK
						   SET AUTO_LOAD_STATUS = 'REGISTERED', UPDATED_AT = '2026-11-30 00:10:00'
						 WHERE RAW_DATA_ID = 1 AND AUTO_LOAD_STATUS = 'PENDING';
						UPDATE SCHED_TRANSFORM_TASK
						   SET STATUS = 'SUCCESS', AUTO_LOAD_STATUS = 'PENDING',
						       FINISHED_AT = '2026-11-30 00:10:00', UPDATED_AT = '2026-11-30 00:10:00'
						 WHERE RAW_DATA_ID = 2 AND STATUS = 'RUNNING';
						INSERT INTO SCHED_ANALYSIS_LOAD_SOURCE VALUES
						    (1, 'FAILED', '2026-11-30 00:10:00', '2026-11-30 00:12:00');
						""");
			}
			session.clearCache();
			DashboardPipelineSummaryDto summary = mapper.findPipelineSummary(1L, todayStart, recentStart, QUERIED_AT);
			assertThat(summary.getTodayRawDataCount()).isEqualTo(1);
			assertThat(summary.getRecentRawDataCount()).isEqualTo(2);
			assertThat(summary.getRecentApiSuccessCount()).isEqualTo(1);
			assertThat(summary.getRecentApiFailedCount()).isZero();
			assertThat(summary.getPendingTransformCount()).isEqualTo(1);
			assertThat(summary.getRecentTransformSuccessCount()).isEqualTo(4);
			assertThat(summary.getPendingAutoLoadCount()).isEqualTo(1);
			assertThat(summary.getRecentAutoLoadEligibleCount()).isEqualTo(4);
			assertThat(summary.getRecentAutoLoadRegisteredCount()).isEqualTo(1);
			assertThat(summary.getRecentAutoLoadFailedCount()).isEqualTo(1);
			assertThat(summary.getPendingLoadCount()).isZero();
			assertThat(summary.getRecentLoadCreatedCount()).isEqualTo(1);
			assertThat(summary.getRecentLoadFailedCount()).isEqualTo(1);

			DashboardPipelineSummaryDto all = mapper.findPipelineSummary(null, todayStart, recentStart, QUERIED_AT);
			assertThat(all.getPendingTransformCount()).isEqualTo(2);
			assertThat(all.getPendingLoadCount()).isEqualTo(1);
			assertThat(all.getRecentApiFailedCount()).isEqualTo(1);
			assertThat(mapper.findPipelineSummary(99L, todayStart, recentStart, QUERIED_AT))
					.isEqualTo(new DashboardPipelineSummaryDto());

			try (Statement statement = connection.createStatement()) {
				statement.execute("""
						UPDATE SCHED_ANALYSIS_LOAD_SOURCE
						   SET STATUS = 'PENDING', FINISHED_AT = NULL
						 WHERE RAW_DATA_ID = 1;
						""");
			}
			session.clearCache();

			DashboardPipelineSummaryDto retried = mapper.findPipelineSummary(1L, todayStart, recentStart, QUERIED_AT);
			assertThat(retried.getPendingLoadCount()).isEqualTo(1);
			assertThat(retried.getRecentLoadFailedCount()).isZero();
			assertThat(retried.getRecentLoadCreatedCount()).isEqualTo(1);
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

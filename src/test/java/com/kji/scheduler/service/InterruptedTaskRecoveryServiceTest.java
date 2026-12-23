package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.io.InputStream;
import java.sql.ResultSet;
import java.sql.Statement;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.context.WebServerGracefulShutdownLifecycle;
import org.springframework.scheduling.quartz.SchedulerFactoryBean;

import com.kji.scheduler.mapper.AnalysisLoadMapper;
import com.kji.scheduler.mapper.ExternalApiExecutionLogMapper;
import com.kji.scheduler.mapper.TransformTaskMapper;

/**
 * 서버 종료로 멈춘 작업의 정리 결과를 실제 Mapper SQL로 확인한다.
 */
class InterruptedTaskRecoveryServiceTest {

	private SqlSession session;
	private InterruptedTaskRecoveryService recoveryService;

	@BeforeEach
	void setUp() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);

		for (String name : List.of("ExternalApiExecutionLogMapper", "TransformTaskMapper", "AnalysisLoadMapper")) {
			String resource = "mapper/" + name + ".xml";
			try (InputStream input = Resources.getResourceAsStream(resource)) {
				new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
			}
		}

		session = new SqlSessionFactoryBuilder().build(configuration).openSession();
		recoveryService = new InterruptedTaskRecoveryService(
				session.getMapper(ExternalApiExecutionLogMapper.class),
				session.getMapper(TransformTaskMapper.class),
				session.getMapper(AnalysisLoadMapper.class));

		execute("""
				CREATE TABLE SCHED_EXTERNAL_API_EXEC_LOG (
				    EXECUTION_ID VARCHAR(36) PRIMARY KEY, STATUS VARCHAR(20), ERROR_MESSAGE VARCHAR(100), FINISHED_AT TIMESTAMP
				);
				CREATE TABLE SCHED_TRANSFORM_TASK (
				    ID BIGINT PRIMARY KEY, STATUS VARCHAR(20), ATTEMPT_COUNT INT, STARTED_AT TIMESTAMP, UPDATED_AT TIMESTAMP
				);
				CREATE TABLE SCHED_ANALYSIS_LOAD_SOURCE (
				    ID BIGINT PRIMARY KEY, STATUS VARCHAR(20), ATTEMPT_COUNT INT, STARTED_AT TIMESTAMP, UPDATED_AT TIMESTAMP
				);
				INSERT INTO SCHED_EXTERNAL_API_EXEC_LOG VALUES
				    ('running', 'RUNNING', NULL, NULL),
				    ('success', 'SUCCESS', NULL, '2026-12-01 09:00:00'),
				    ('failed', 'FAILED', 'Timeout', '2026-12-01 09:00:00');
				INSERT INTO SCHED_TRANSFORM_TASK VALUES
				    (1, 'RUNNING', 2, '2026-12-01 09:00:00', NULL), (2, 'SUCCESS', 1, '2026-12-01 09:00:00', NULL),
				    (3, 'FAILED', 1, '2026-12-01 09:00:00', NULL), (4, 'PENDING', 0, NULL, NULL);
				INSERT INTO SCHED_ANALYSIS_LOAD_SOURCE SELECT * FROM SCHED_TRANSFORM_TASK;
				""");
	}

	@AfterEach
	void tearDown() {
		session.close();
	}

	@Test
	void recoversOnlyRunningTasks() throws Exception {

		recoveryService.start();

		// 1. 멈춘 수집만 중단 사유와 함께 실패로 끝나고, 이미 끝난 실행은 그대로여야 한다.
		assertThat(value("SELECT STATUS || '/' || ERROR_MESSAGE FROM SCHED_EXTERNAL_API_EXEC_LOG WHERE EXECUTION_ID = 'running'"))
				.isEqualTo("FAILED/서버 종료로 실행이 중단되었습니다.");
		assertThat(value("SELECT FINISHED_AT FROM SCHED_EXTERNAL_API_EXEC_LOG WHERE EXECUTION_ID = 'running'")).isNotNull();
		assertThat(value("SELECT STATUS FROM SCHED_EXTERNAL_API_EXEC_LOG WHERE EXECUTION_ID = 'success'")).isEqualTo("SUCCESS");
		assertThat(value("SELECT ERROR_MESSAGE FROM SCHED_EXTERNAL_API_EXEC_LOG WHERE EXECUTION_ID = 'failed'")).isEqualTo("Timeout");

		// 2. 멈춘 가공과 적재만 시도 횟수를 유지한 채 대기로 돌아가야 한다.
		for (String table : List.of("SCHED_TRANSFORM_TASK", "SCHED_ANALYSIS_LOAD_SOURCE")) {
			assertThat(value("SELECT LISTAGG(STATUS, ',') WITHIN GROUP (ORDER BY ID) FROM " + table))
					.isEqualTo("PENDING,SUCCESS,FAILED,PENDING");
			assertThat(value("SELECT ATTEMPT_COUNT FROM " + table + " WHERE ID = 1 AND STARTED_AT IS NULL")).isEqualTo("2");
		}
	}

	@Test
	void continuesWhenOneStepFails() throws Exception {

		// 1. 가공 작업 정리가 실패하는 상황을 준비한다.
		execute("DROP TABLE SCHED_TRANSFORM_TASK");

		// 2. 서버 시작을 막지 않고 적재 작업까지 정리해야 한다.
		assertThatCode(recoveryService::start).doesNotThrowAnyException();
		assertThat(recoveryService.isRunning()).isTrue();
		assertThat(value("SELECT STATUS FROM SCHED_ANALYSIS_LOAD_SOURCE WHERE ID = 1")).isEqualTo("PENDING");
	}

	@Test
	void startsBeforeQuartzAndWebServer() {
		assertThat(recoveryService.isAutoStartup()).isTrue();
		assertThat(recoveryService.getPhase()).isLessThan(new SchedulerFactoryBean().getPhase());
		
		// 웹 서버 시작 순서는 종료 처리 순서보다 1024 작다.
		assertThat(recoveryService.getPhase()).isLessThan(WebServerGracefulShutdownLifecycle.SMART_LIFECYCLE_PHASE - 1024);
	}

	private void execute(String sql) throws Exception {
		try (Statement statement = session.getConnection().createStatement()) {
			statement.execute(sql);
		}
	}

	private String value(String sql) throws Exception {
		try (Statement statement = session.getConnection().createStatement();
				ResultSet resultSet = statement.executeQuery(sql)) {
			assertThat(resultSet.next()).isTrue();
			return resultSet.getString(1);
		}
	}
}

package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Savepoint;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.UUID;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.exceptions.PersistenceException;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;

import com.kji.scheduler.dto.AutoTaskRegistrationDto;

class AutoTaskRegistrationMapperTest {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 7, 12, 0);

	@Test
	void keepsOneRequestPerRuleOrModelAndLinksOnlyTheCorrectTaskType() throws Exception {
		try (SqlSession session = createSessionFactory().openSession()) {
			createSchema(session);
			AutoTaskRegistrationMapper mapper = session.getMapper(AutoTaskRegistrationMapper.class);

			AutoTaskRegistrationDto firstTransform = transformRegistration(101L);
			AutoTaskRegistrationDto secondTransform = transformRegistration(102L);
			AutoTaskRegistrationDto load = loadRegistration();
			assertThat(mapper.insertAutoTaskRegistration(firstTransform)).isEqualTo(1);
			assertThat(mapper.insertAutoTaskRegistration(secondTransform)).isEqualTo(1);
			assertThat(mapper.insertAutoTaskRegistration(transformRegistration(101L))).isZero();
			assertThat(mapper.insertAutoTaskRegistration(load)).isEqualTo(1);
			assertThat(mapper.insertAutoTaskRegistration(loadRegistration())).isZero();

			Long firstTransformId = firstTransform.getRegistrationId();
			Long secondTransformId = secondTransform.getRegistrationId();
			Long loadId = load.getRegistrationId();
			assertThat(mapper.findPendingAutoTaskRegistrationIds("TRANSFORM", NOW, 10))
					.containsExactly(firstTransformId, secondTransformId);
			assertThat(mapper.findPendingAutoTaskRegistrationIds("TRANSFORM", NOW, 1)).containsExactly(firstTransformId);
			assertThat(mapper.lockPendingAutoTaskRegistration(firstTransformId, NOW)).satisfies(request -> {
				assertThat(request.getRawDataId()).isEqualTo(10L);
				assertThat(request.getTransformRuleVersionId()).isEqualTo(101L);
			});

			assertThat(mapper.findPendingAutoTaskRegistrationIds("LOAD", NOW, 10)).containsExactly(loadId);
			assertThat(mapper.lockPendingAutoTaskRegistration(loadId, NOW)).satisfies(request -> {
				assertThat(request.getTransformResultId()).isEqualTo(501L);
				assertThat(request.getAnalysisModelVersionId()).isEqualTo(601L);
			});
			Savepoint beforeInvalidUpdate = session.getConnection().setSavepoint();
			load.setTransformTaskId(1001L);
			assertThatThrownBy(() -> mapper.updateAutoTaskRegistrationComplete(load, false))
					.isInstanceOf(PersistenceException.class);
			session.getConnection().rollback(beforeInvalidUpdate);
			load.setTransformTaskId(null);
			load.setAnalysisLoadSourceId(1101L);
			assertThat(mapper.updateAutoTaskRegistrationComplete(load, true)).isEqualTo(1);
			assertThat(mapper.updateAutoTaskRegistrationComplete(load, false)).isZero();
			firstTransform.setTransformTaskId(1001L);
			assertThat(mapper.updateAutoTaskRegistrationComplete(firstTransform, false)).isEqualTo(1);
			assertThat(mapper.findPendingAutoTaskRegistrationIds("TRANSFORM", NOW, 10)).containsExactly(secondTransformId);
			assertThat(mapper.findPendingAutoTaskRegistrationIds("LOAD", NOW, 10)).isEmpty();
		}
	}

	@Test
	void skipsLockedRequestsAndRejectsLateFailureUpdates() throws Exception {
		SqlSessionFactory sessionFactory = createSessionFactory();
		try (SqlSession firstSession = sessionFactory.openSession(); SqlSession secondSession = sessionFactory.openSession()) {
			createSchema(firstSession);
			AutoTaskRegistrationMapper first = firstSession.getMapper(AutoTaskRegistrationMapper.class);
			AutoTaskRegistrationMapper second = secondSession.getMapper(AutoTaskRegistrationMapper.class);
			AutoTaskRegistrationDto registration = transformRegistration(101L);
			first.insertAutoTaskRegistration(registration);
			firstSession.commit();

			Long id = registration.getRegistrationId();
			AutoTaskRegistrationDto lateFailure = first.lockPendingAutoTaskRegistration(id, NOW);
			assertThat(lateFailure).isNotNull();
			assertThat(second.lockPendingAutoTaskRegistration(id, NOW)).isNull();
			firstSession.rollback(true);

			LocalDateTime retryAt = NOW.plusMinutes(5);
			AutoTaskRegistrationDto retry = second.lockPendingAutoTaskRegistration(id, NOW);
			assertThat(retry).isNotNull();
			retry.setNextAttemptAt(retryAt);
			retry.setErrorMessage("임시 등록 실패");
			assertThat(second.updateAutoTaskRegistrationFailure(retry)).isEqualTo(1);
			secondSession.commit();

			lateFailure.setErrorMessage("늦게 도착한 실패");
			assertThat(first.updateAutoTaskRegistrationFailure(lateFailure)).isZero();
			assertThat(first.findPendingAutoTaskRegistrationIds("TRANSFORM", NOW, 10)).isEmpty();
			AutoTaskRegistrationDto finalFailure = first.lockPendingAutoTaskRegistration(id, retryAt);
			assertThat(finalFailure).satisfies(request -> {
				assertThat(request.getAttemptCount()).isEqualTo(1);
				assertThat(request.getNextAttemptAt()).isEqualTo(retryAt);
				assertThat(request.getErrorMessage()).isEqualTo("임시 등록 실패");
			});
			finalFailure.setNextAttemptAt(null);
			finalFailure.setErrorMessage("최종 등록 실패");
			assertThat(first.updateAutoTaskRegistrationFailure(finalFailure)).isEqualTo(1);
			assertThat(first.findPendingAutoTaskRegistrationIds("TRANSFORM", retryAt, 10)).isEmpty();
			finalFailure.setTransformTaskId(1001L);
			assertThat(first.updateAutoTaskRegistrationComplete(finalFailure, false)).isZero();
		}
	}

	private AutoTaskRegistrationDto transformRegistration(Long transformRuleVersionId) {
		AutoTaskRegistrationDto registration = new AutoTaskRegistrationDto();
		registration.setRegistrationType("TRANSFORM");
		registration.setRawDataId(10L);
		registration.setTransformRuleVersionId(transformRuleVersionId);
		return registration;
	}

	private AutoTaskRegistrationDto loadRegistration() {
		AutoTaskRegistrationDto registration = new AutoTaskRegistrationDto();
		registration.setRegistrationType("LOAD");
		registration.setTransformResultId(501L);
		registration.setAnalysisModelVersionId(601L);
		return registration;
	}

	private SqlSessionFactory createSessionFactory() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/AutoTaskRegistrationMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}
		return new SqlSessionFactoryBuilder().build(configuration);
	}

	private void createSchema(SqlSession session) throws Exception {
		String migration;
		try (InputStream input = Resources.getResourceAsStream("db/postgresql/migration/20261207_auto_task_registration.sql")) {
			migration = new String(input.readAllBytes(), StandardCharsets.UTF_8);
		}
		try (Statement statement = session.getConnection().createStatement()) {
			statement.execute("""
					CREATE TABLE SCHED_COLLECT_RAW_DATA (RAW_DATA_ID BIGINT PRIMARY KEY);
					CREATE TABLE SCHED_TRANSFORM_RULE_VERSION (TRANSFORM_RULE_VERSION_ID BIGINT PRIMARY KEY);
					CREATE TABLE SCHED_TRANSFORM_RESULT (TRANSFORM_RESULT_ID BIGINT PRIMARY KEY);
					CREATE TABLE SCHED_ANALYSIS_MODEL_VERSION (ANALYSIS_MODEL_VERSION_ID BIGINT PRIMARY KEY);
					CREATE TABLE SCHED_TRANSFORM_TASK (TRANSFORM_TASK_ID BIGINT PRIMARY KEY);
					CREATE TABLE SCHED_ANALYSIS_LOAD_SOURCE (ANALYSIS_LOAD_SOURCE_ID BIGINT PRIMARY KEY);
					INSERT INTO SCHED_COLLECT_RAW_DATA VALUES (10);
					INSERT INTO SCHED_TRANSFORM_RULE_VERSION VALUES (101), (102);
					INSERT INTO SCHED_TRANSFORM_RESULT VALUES (501);
					INSERT INTO SCHED_ANALYSIS_MODEL_VERSION VALUES (601);
					INSERT INTO SCHED_TRANSFORM_TASK VALUES (1001);
					INSERT INTO SCHED_ANALYSIS_LOAD_SOURCE VALUES (1101);
					""");
			statement.execute(migration.substring(migration.indexOf("CREATE TABLE"), migration.indexOf("CREATE UNIQUE INDEX")));
			// H2는 부분 인덱스를 지원하지 않으므로 유형별 NULL 제약과 열 전체의 고유 인덱스를 조합한다.
			statement.execute("""
					CREATE UNIQUE INDEX uq_auto_task_registration_transform
					    ON SCHED_AUTO_TASK_REGISTRATION (RAW_DATA_ID, TRANSFORM_RULE_VERSION_ID);
					CREATE UNIQUE INDEX uq_auto_task_registration_load
					    ON SCHED_AUTO_TASK_REGISTRATION (TRANSFORM_RESULT_ID, ANALYSIS_MODEL_VERSION_ID);
					""");
		}
	}
}

package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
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

import com.kji.scheduler.dto.JobHistoryDto;
import com.kji.scheduler.dto.JobHistorySearchDto;
import com.kji.scheduler.dto.JobInfoDto;
import com.kji.scheduler.dto.JobListSearchDto;

class DynamicJobMapperTest {

	private Connection keepAlive;
	private SqlSession session;
	private DynamicJobMapper mapper;

	@BeforeEach
	void setUp() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		keepAlive = DriverManager.getConnection(url, "sa", "");

		try (Statement statement = keepAlive.createStatement()) {
			statement.execute("""
					CREATE TABLE QRTZ_JOB_DETAILS (
					    JOB_NAME VARCHAR(200), JOB_GROUP VARCHAR(200), JOB_CLASS_NAME VARCHAR(250),
					    DESCRIPTION VARCHAR(250), IS_DURABLE BOOLEAN, JOB_DATA VARBINARY(1000)
					);
					CREATE TABLE QRTZ_TRIGGERS (
					    TRIGGER_NAME VARCHAR(200), TRIGGER_GROUP VARCHAR(200), JOB_NAME VARCHAR(200), JOB_GROUP VARCHAR(200),
					    TRIGGER_STATE VARCHAR(16), TRIGGER_TYPE VARCHAR(8), START_TIME BIGINT, END_TIME BIGINT,
					    NEXT_FIRE_TIME BIGINT, PREV_FIRE_TIME BIGINT, MISFIRE_INSTR SMALLINT, PRIORITY INT
					);
					CREATE TABLE QRTZ_CRON_TRIGGERS (
					    TRIGGER_NAME VARCHAR(200), TRIGGER_GROUP VARCHAR(200), CRON_EXPRESSION VARCHAR(120), TIME_ZONE_ID VARCHAR(80)
					);
					CREATE TABLE QRTZ_SIMPLE_TRIGGERS (
					    TRIGGER_NAME VARCHAR(200), TRIGGER_GROUP VARCHAR(200),
					    REPEAT_COUNT BIGINT, REPEAT_INTERVAL BIGINT, TIMES_TRIGGERED BIGINT
					);
					""");
			insertJob(statement, "apartment", "tradeJob_seoul", "WAITING");
			insertJob(statement, "apartment", "tradeJob_metro", "ACQUIRED");
			insertJob(statement, "apartment", "rentJob", "PAUSED");
			insertJob(statement, "officetel", "tradeJob_seoul", "PAUSED_BLOCKED");
			insertJob(statement, "officetel", "blockedJob", "BLOCKED");
			insertJob(statement, "officetel", "errorJob", "ERROR");
			insertJob(statement, "DEFAULT", "noTriggerJob", null);
		}

		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/DynamicJobMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}
		session = new SqlSessionFactoryBuilder().build(configuration).openSession();
		mapper = session.getMapper(DynamicJobMapper.class);
	}

	@AfterEach
	void tearDown() throws Exception {
		session.close();
		keepAlive.close();
	}

	@Test
	void filtersByPartialNameIgnoringCaseAndExactGroup() {
		JobListSearchDto search = new JobListSearchDto();
		search.setJobName("TRADEjob");
		assertJobs(search, "apartment:tradeJob_metro", "apartment:tradeJob_seoul", "officetel:tradeJob_seoul");

		search.setJobGroup("officetel");
		assertJobs(search, "officetel:tradeJob_seoul");

		// 그룹은 선택 목록에서 고르므로 일부만 일치하는 그룹은 조회하지 않는다.
		search.setJobGroup("office");
		assertJobs(search);
	}

	@Test
	void filtersByDisplayedTriggerState() {
		JobListSearchDto search = new JobListSearchDto();

		search.setTriggerState("NORMAL");
		assertJobs(search, "apartment:tradeJob_metro", "apartment:tradeJob_seoul");

		search.setTriggerState("PAUSED");
		assertJobs(search, "apartment:rentJob", "officetel:tradeJob_seoul");

		search.setTriggerState("BLOCKED");
		assertJobs(search, "officetel:blockedJob");

		search.setTriggerState("ERROR");
		assertJobs(search, "officetel:errorJob");

		search.setTriggerState("NONE");
		assertJobs(search, "DEFAULT:noTriggerJob");
	}

	@Test
	void pagesWithoutOverlapAndKeepsTotalCount() {
		JobListSearchDto search = new JobListSearchDto();
		search.setSize(4);
		List<String> firstPage = findKeys(search);

		search.setPage(2);
		List<String> secondPage = findKeys(search);

		assertThat(firstPage).hasSize(4);
		assertThat(secondPage).hasSize(3).doesNotContainAnyElementsOf(firstPage);
		assertThat(mapper.countJobList(search)).isEqualTo(7);
	}

	@Test
	void findsDistinctJobGroups() {
		assertThat(mapper.findJobGroups()).containsExactly("DEFAULT", "apartment", "officetel");
	}

	@Test
	void filtersHistoryByExactGroupAndKeepsGroupsOfDeletedJobs() throws Exception {
		try (Statement statement = keepAlive.createStatement()) {
			statement.execute("""
					CREATE TABLE SCHED_EXEC_LOG (
					    LOG_ID BIGINT PRIMARY KEY, FIRE_INSTANCE_ID VARCHAR(95), JOB_NAME VARCHAR(200), JOB_GROUP VARCHAR(200),
					    TRIGGER_NAME VARCHAR(200), TRIGGER_GROUP VARCHAR(200), SCHEDULED_FIRE_TIME TIMESTAMP,
					    ACTUAL_FIRE_TIME TIMESTAMP, FINISHED_AT TIMESTAMP, RUN_MILLIS BIGINT, STATUS VARCHAR(20),
					    EXCEPTION_MESSAGE VARCHAR(4000), CREATED_AT TIMESTAMP
					);
					INSERT INTO SCHED_EXEC_LOG (LOG_ID, JOB_NAME, JOB_GROUP, CREATED_AT) VALUES
					    (1, 'tradeJob', 'apartment', '2027-01-01 01:00:00'),
					    (2, 'rentJob', 'apartmentRent', '2027-01-01 02:00:00'),
					    (3, 'tradeJob', 'apartment', '2027-01-01 03:00:00'),
					    (4, 'deletedJob', 'deletedGroup', '2027-01-01 04:00:00');
					""");
		}

		// 이름이 겹치는 다른 그룹은 조회하지 않는다.
		JobHistorySearchDto search = new JobHistorySearchDto();
		search.setJobGroup("apartment");
		assertThat(mapper.findJobHistory(search)).extracting(JobHistoryDto::getLogId).containsExactly(3L, 1L);
		assertThat(mapper.countJobHistory(search)).isEqualTo(2);

		// 등록된 Job이 없어도 이력에 있는 그룹은 선택할 수 있다.
		assertThat(mapper.findJobHistoryGroups()).containsExactly("apartment", "apartmentRent", "deletedGroup");
	}

	private void assertJobs(JobListSearchDto search, String... expected) {
		assertThat(findKeys(search)).containsExactly(expected);
		assertThat(mapper.countJobList(search)).isEqualTo(expected.length);
	}

	private List<String> findKeys(JobListSearchDto search) {
		return mapper.findJobList(search).stream().map(this::toKey).toList();
	}

	private String toKey(JobInfoDto job) {
		return job.getJobGroup() + ":" + job.getJobName();
	}

	private void insertJob(Statement statement, String group, String name, String triggerState) throws Exception {
		statement.execute("INSERT INTO QRTZ_JOB_DETAILS (JOB_NAME, JOB_GROUP) VALUES ('%s', '%s')".formatted(name, group));

		if (triggerState != null) {
			statement.execute("""
					INSERT INTO QRTZ_TRIGGERS (TRIGGER_NAME, TRIGGER_GROUP, JOB_NAME, JOB_GROUP, TRIGGER_STATE, TRIGGER_TYPE)
					VALUES ('%sTrigger', '%s', '%s', '%s', '%s', 'CRON')
					""".formatted(name, group, name, group, triggerState));
		}
	}
}

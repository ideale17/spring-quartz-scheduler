package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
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

import com.kji.scheduler.dto.AnalysisLoadScopeTargetDto;
import com.kji.scheduler.dto.AnalysisModelDto;
import com.kji.scheduler.service.AnalysisLoadScopeService;
import com.kji.scheduler.service.AnalysisTargetTablePolicy;

/**
 * 범위 교체 적재의 실행 묶음 판단과 이전 적재분 정리를 실제 Mapper SQL로 확인한다.
 */
class AnalysisLoadScopeMapperTest {

	private static final String SCOPE = "hash-202401";
	private static final String SCOPE_INCOMPLETE = "hash-202402";

	private SqlSession session;
	private AnalysisLoadMapper mapper;

	@BeforeEach
	void setUp() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/AnalysisLoadMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}

		session = new SqlSessionFactoryBuilder().build(configuration).openSession();
		mapper = session.getMapper(AnalysisLoadMapper.class);

		try (Statement statement = session.getConnection().createStatement()) {
			statement.execute("""
					CREATE TABLE SCHED_EXTERNAL_API_EXEC_LOG (
					    EXECUTION_ID VARCHAR(36) PRIMARY KEY, SOURCE_EXECUTION_ID VARCHAR(36), REPROCESS_MODE VARCHAR(20),
					    STATUS VARCHAR(20), STARTED_AT TIMESTAMP
					);
					CREATE TABLE SCHED_EXTERNAL_API_REQUEST (
					    REQUEST_ID BIGINT PRIMARY KEY, EXECUTION_ID VARCHAR(36), COMBINATION_NO INT
					);
					CREATE TABLE SCHED_EXTERNAL_API_REQUEST_PARAM (
					    REQUEST_PARAM_ID BIGINT PRIMARY KEY, REQUEST_ID BIGINT, PARAM_LOCATION VARCHAR(20),
					    PARAM_NAME VARCHAR(200), PARAM_VALUE VARCHAR(1000)
					);
					CREATE TABLE SCHED_COLLECT_RAW_DATA (RAW_DATA_ID BIGINT PRIMARY KEY, EXECUTION_ID VARCHAR(36), REQUEST_ID BIGINT);
					CREATE TABLE SCHED_ANALYSIS_MODEL (ANALYSIS_MODEL_ID BIGINT PRIMARY KEY, LOAD_STRATEGY VARCHAR(20));
					CREATE TABLE SCHED_ANALYSIS_MODEL_VERSION (ANALYSIS_MODEL_VERSION_ID BIGINT PRIMARY KEY, ANALYSIS_MODEL_ID BIGINT);
					CREATE TABLE SCHED_ANALYSIS_LOAD_SOURCE (
					    ANALYSIS_LOAD_SOURCE_ID BIGINT PRIMARY KEY, ANALYSIS_MODEL_VERSION_ID BIGINT, RAW_DATA_ID BIGINT,
					    STATUS VARCHAR(20), SCOPE_KEY VARCHAR(1000), SCOPE_HASH VARCHAR(64), SCOPE_CHAIN_ID VARCHAR(36),
					    REPLACED_AT TIMESTAMP, REPLACED_BY_LOAD_SOURCE_ID BIGINT, UPDATED_AT TIMESTAMP
					);
					CREATE SCHEMA IF NOT EXISTS PUBLIC;
					CREATE TABLE PUBLIC.REAL_ESTATE_SALE_TRADE (TRADE_ID BIGINT PRIMARY KEY, ANALYSIS_LOAD_SOURCE_ID BIGINT);

					INSERT INTO SCHED_ANALYSIS_MODEL VALUES (5, 'REPLACE_SCOPE'), (6, 'APPEND');
					INSERT INTO SCHED_ANALYSIS_MODEL_VERSION VALUES (51, 5), (52, 5), (61, 6);

					-- A: 성공한 첫 수집 / B: 실패 후 이어서 실행으로 완료 / C: 처음부터 재실행했지만 실패
					INSERT INTO SCHED_EXTERNAL_API_EXEC_LOG VALUES
					    ('a1', NULL, NULL, 'SUCCESS', '2026-12-12 10:00:00'),
					    ('b1', NULL, NULL, 'FAILED', '2026-12-13 10:00:00'),
					    ('b2', 'b1', 'RESUME', 'SUCCESS', '2026-12-13 11:00:00'),
					    ('c1', 'b1', 'RESTART', 'FAILED', '2026-12-14 10:00:00'),
					    ('d1', NULL, NULL, 'SUCCESS', '2026-12-12 09:00:00'),
					    ('e1', NULL, NULL, 'SUCCESS', '2026-12-13 09:00:00');
					INSERT INTO SCHED_EXTERNAL_API_REQUEST VALUES
					    (101, 'a1', 1), (102, 'a1', 1),
					    (201, 'b1', 1), (202, 'b2', 1), (203, 'b2', 2),
					    (301, 'c1', 1),
					    (401, 'd1', 1),
					    (501, 'e1', 1), (502, 'e1', 1);
					INSERT INTO SCHED_EXTERNAL_API_REQUEST_PARAM VALUES
					    (1, 202, 'QUERY', 'LAWD_CD', '11110'),
					    (2, 202, 'QUERY', 'DEAL_YMD', '202401'),
					    (3, 202, 'HEADER', 'LAWD_CD', 'ignored');
					INSERT INTO SCHED_COLLECT_RAW_DATA VALUES
					    (1, 'a1', 101), (2, 'a1', 102),
					    (3, 'b1', 201), (4, 'b2', 202),
					    (5, 'c1', 301),
					    (6, 'd1', 401),
					    (7, 'e1', 501), (8, 'e1', 502);
					INSERT INTO SCHED_ANALYSIS_LOAD_SOURCE VALUES
					    (1, 51, 1, 'SUCCESS', '{"DEAL_YMD":"202401","LAWD_CD":"11110"}', 'hash-202401', 'a1', NULL, NULL, '2026-12-12 10:10:00'),
					    (2, 51, 2, 'SUCCESS', '{"DEAL_YMD":"202401","LAWD_CD":"11110"}', 'hash-202401', 'a1', NULL, NULL, '2026-12-12 10:10:00'),
					    (3, 51, 3, 'SUCCESS', '{"DEAL_YMD":"202401","LAWD_CD":"11110"}', 'hash-202401', 'b1', NULL, NULL, '2026-12-13 10:10:00'),
					    (4, 51, 4, 'SUCCESS', '{"DEAL_YMD":"202401","LAWD_CD":"11110"}', 'hash-202401', 'b1', NULL, NULL, '2026-12-13 11:10:00'),
					    (5, 51, 5, 'SUCCESS', '{"DEAL_YMD":"202401","LAWD_CD":"11110"}', 'hash-202401', 'c1', NULL, NULL, '2026-12-14 10:10:00'),
					    (6, 51, 6, 'SUCCESS', '{"DEAL_YMD":"202402","LAWD_CD":"11110"}', 'hash-202402', 'd1', NULL, NULL, '2026-12-12 09:10:00'),
					    (7, 51, 7, 'SUCCESS', '{"DEAL_YMD":"202402","LAWD_CD":"11110"}', 'hash-202402', 'e1', NULL, NULL, '2026-12-13 09:10:00'),
					    (8, 51, 8, 'FAILED', '{"DEAL_YMD":"202402","LAWD_CD":"11110"}', 'hash-202402', 'e1', NULL, NULL, '2026-12-13 09:10:00'),
					    (9, 61, 1, 'SUCCESS', '{"DEAL_YMD":"202401","LAWD_CD":"11110"}', 'hash-202401', 'a1', NULL, NULL, '2026-12-12 10:10:00'),
					    (10, 61, 3, 'SUCCESS', '{"DEAL_YMD":"202401","LAWD_CD":"11110"}', 'hash-202401', 'b1', NULL, NULL, '2026-12-13 10:10:00');
					INSERT INTO PUBLIC.REAL_ESTATE_SALE_TRADE VALUES
					    (1001, 1), (1002, 1), (2001, 2), (3001, 3), (4001, 4), (5001, 5), (6001, 6), (7001, 7);
					""");
		}
	}

	@AfterEach
	void tearDown() {
		session.close();
	}

	@Test
	void findsChainRootOnlyThroughResumeLinks() {
		assertThat(mapper.findExecutionChainRootId("b2")).isEqualTo("b1");
		assertThat(mapper.findExecutionChainRootId("b1")).isEqualTo("b1");
		// 처음부터 재실행은 새 실행 묶음으로 본다.
		assertThat(mapper.findExecutionChainRootId("c1")).isEqualTo("c1");
	}

	@Test
	void readsRequestParamsWithQueryFirst() {
		assertThat(mapper.findRequestParams(202L))
				.extracting(param -> param.getParamLocation() + ":" + param.getParamName() + "=" + param.getParamValue())
				.containsExactly("QUERY:LAWD_CD=11110", "QUERY:DEAL_YMD=202401", "HEADER:LAWD_CD=ignored");
	}

	@Test
	void findsCleanupTargetsAfterLastScope() {
		// 처음에는 모델과 범위 해시 순서로 앞에서부터 조회한다. 추가만 하는 모델(6)은 대상이 아니다.
		assertThat(mapper.findScopeCleanupTargets(null, null, 1))
				.extracting(AnalysisLoadScopeTargetDto::getAnalysisModelId, AnalysisLoadScopeTargetDto::getScopeHash)
				.containsExactly(tuple(5L, SCOPE));
		// 지난번에 본 범위 다음부터 조회한다.
		assertThat(mapper.findScopeCleanupTargets(5L, SCOPE, 1))
				.extracting(AnalysisLoadScopeTargetDto::getScopeHash)
				.containsExactly(SCOPE_INCOMPLETE);
		// 마지막 범위 다음에는 남은 범위가 없다.
		assertThat(mapper.findScopeCleanupTargets(5L, SCOPE_INCOMPLETE, 1)).isEmpty();
	}

	@Test
	void countsChainExecutionsAndLoadedRawData() {
		// 실패 후 이어서 실행이 성공했고 받은 원본 2개가 모두 적재되었다.
		assertThat(status(5L, "b1")).isEqualTo("1/2/2");
		// 처음부터 재실행했지만 실패한 채 끝났다.
		assertThat(status(5L, "c1")).isEqualTo("0/1/1");
		// 실행은 성공했지만 받은 원본 하나의 적재가 실패했다.
		assertThat(status(5L, "e1")).isEqualTo("1/2/1");
		// 다른 모델로는 원본 4가 적재되지 않았다.
		assertThat(status(6L, "b1")).isEqualTo("1/2/1");
	}

	@Test
	void findsPreviousLoadsOfSameRawDataInSameModelOnly() throws Exception {
		try (Statement statement = session.getConnection().createStatement()) {
			statement.execute("""
					INSERT INTO SCHED_ANALYSIS_LOAD_SOURCE VALUES
					    (11, 52, 1, 'RUNNING', NULL, NULL, NULL, NULL, NULL, '2026-12-15 10:00:00')
					""");
		}

		// 모델 5의 다른 버전으로 먼저 적재한 1만 찾는다. 모델 6의 적재 9와 자기 자신 11은 제외한다.
		assertThat(mapper.findPreviousLoadsOfRawData(5L, 1L, 11L)).containsExactly(1L);
	}

	@Test
	void replacesOlderCompletedChainAndKeepsIncompleteNewerOne() throws Exception {
		// H2에서는 대문자 이름으로 만든 테이블이므로 같은 이름을 모델의 대상 테이블로 둔다.
		AnalysisModelDto model = new AnalysisModelDto();
		model.setTargetSchema("PUBLIC");
		model.setTargetTable("REAL_ESTATE_SALE_TRADE");
		AnalysisModelMapper modelMapper = mock(AnalysisModelMapper.class);
		when(modelMapper.findAnalysisModel(5L)).thenReturn(model);
		AnalysisTargetTablePolicy policy = mock(AnalysisTargetTablePolicy.class);

		AnalysisLoadScopeService service = new AnalysisLoadScopeService(mapper, modelMapper, policy);

		assertThat(service.findCleanupTargets(10))
				.extracting(AnalysisLoadScopeTargetDto::getScopeHash, AnalysisLoadScopeTargetDto::getScopeKey)
				.containsExactly(
						tuple(SCOPE, "{\"DEAL_YMD\":\"202401\",\"LAWD_CD\":\"11110\"}"),
						tuple(SCOPE_INCOMPLETE, "{\"DEAL_YMD\":\"202402\",\"LAWD_CD\":\"11110\"}"));

		assertThat(service.cleanupScope(5L, SCOPE)).isEqualTo(2);

		assertThat(replacedBy()).containsExactly("1->3", "2->3");
		assertThat(tradeLoadSourceIds()).containsExactly(3L, 4L, 5L, 6L, 7L);

		verify(policy).validate("PUBLIC", "REAL_ESTATE_SALE_TRADE");

		// 다시 실행해도 결과가 같다.
		assertThat(service.cleanupScope(5L, SCOPE)).isZero();

		// 새 묶음(e1)의 적재가 끝나지 않았고, 이전 묶음(d1)이 가장 최근 완료 묶음이라 그대로 둔다.
		assertThat(service.cleanupScope(5L, SCOPE_INCOMPLETE)).isZero();

		// APPEND 모델의 적재는 대상이 아니다.
		assertThat(service.findCleanupTargets(10))
				.extracting(AnalysisLoadScopeTargetDto::getAnalysisModelId)
				.containsOnly(5L);
	}

	private String status(Long analysisModelId, String chainId) {
		var status = mapper.findChainLoadStatus(analysisModelId, chainId);
		return status.getSuccessExecutionCount() + "/" + status.getReceivedCount() + "/" + status.getLoadedCount();
	}

	private List<String> replacedBy() throws Exception {
		List<String> result = new ArrayList<>();
		try (Statement statement = session.getConnection().createStatement();
				ResultSet rs = statement.executeQuery("""
						SELECT ANALYSIS_LOAD_SOURCE_ID, REPLACED_BY_LOAD_SOURCE_ID
						  FROM SCHED_ANALYSIS_LOAD_SOURCE
						 WHERE REPLACED_AT IS NOT NULL
						 ORDER BY ANALYSIS_LOAD_SOURCE_ID
						""")) {
			while (rs.next()) {
				result.add(rs.getLong(1) + "->" + rs.getLong(2));
			}
		}
		return result;
	}

	private List<Long> tradeLoadSourceIds() throws Exception {
		List<Long> result = new ArrayList<>();
		try (Statement statement = session.getConnection().createStatement();
				ResultSet rs = statement.executeQuery("""
						SELECT DISTINCT ANALYSIS_LOAD_SOURCE_ID
						  FROM PUBLIC.REAL_ESTATE_SALE_TRADE
						 ORDER BY ANALYSIS_LOAD_SOURCE_ID
						""")) {
			while (rs.next()) {
				result.add(rs.getLong(1));
			}
		}
		return result;
	}
}

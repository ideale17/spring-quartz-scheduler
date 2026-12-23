package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.sql.Statement;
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

import com.kji.scheduler.dto.ExternalApiLastRequestDto;

class ExternalApiRequestLogMapperTest {

	@Test
	void findsLastRequestWithSuccessFlag() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/ExternalApiRequestLogMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}

		try (SqlSession session = new SqlSessionFactoryBuilder().build(configuration).openSession()) {
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_EXTERNAL_API_REQUEST (
						    REQUEST_ID BIGINT PRIMARY KEY, EXECUTION_ID VARCHAR(50), REQUEST_SEQUENCE INT,
						    COMBINATION_NO INT, PAGE_NO INT
						);
						CREATE TABLE SCHED_EXTERNAL_API_CALL_LOG (REQUEST_ID BIGINT, ATTEMPT_NO INT, STATUS VARCHAR(20));
						CREATE TABLE SCHED_COLLECT_RAW_DATA (RAW_DATA_ID BIGINT PRIMARY KEY, REQUEST_ID BIGINT);
						INSERT INTO SCHED_EXTERNAL_API_REQUEST VALUES
						    (1, 'E1', 1, 1, 1), (2, 'E1', 2, 1, 2), (3, 'E1', 3, 2, 1),
						    (4, 'E2', 1, 5, NULL), (5, 'E2', 2, 6, NULL),
						    (6, 'E4', 1, 1, 1), (7, 'E4', 2, 1, 2), (8, 'E5', 1, 1, 1);
						INSERT INTO SCHED_EXTERNAL_API_CALL_LOG VALUES
						    (1, 1, 'SUCCESS'), (2, 1, 'SUCCESS'), (3, 1, 'FAILED'), (3, 2, 'FAILED'),
						    (4, 1, 'SUCCESS'), (5, 1, 'FAILED'), (5, 2, 'SUCCESS'),
						    (6, 1, 'SUCCESS'), (7, 1, 'STARTED'), (8, 1, 'STARTED');
						INSERT INTO SCHED_COLLECT_RAW_DATA VALUES (1, 6), (2, 7);
						""");
			}

			ExternalApiRequestLogMapper mapper = session.getMapper(ExternalApiRequestLogMapper.class);

			// 마지막 요청의 모든 시도가 실패했으면 실패로 조회한다.
			ExternalApiLastRequestDto failed = mapper.findLastRequest("E1");
			assertThat(failed.getCombinationNo()).isEqualTo(2);
			assertThat(failed.getPageNo()).isEqualTo(1);
			assertThat(failed.getSuccessYn()).isEqualTo("N");

			// 재시도 끝에 성공한 요청은 성공으로 조회한다.
			ExternalApiLastRequestDto succeeded = mapper.findLastRequest("E2");
			assertThat(succeeded.getCombinationNo()).isEqualTo(6);
			assertThat(succeeded.getPageNo()).isNull();
			assertThat(succeeded.getSuccessYn()).isEqualTo("Y");

			// 원본을 저장한 뒤 호출 성공을 기록하기 전에 서버가 종료된 요청은 성공으로 조회한다.
			ExternalApiLastRequestDto rawSaved = mapper.findLastRequest("E4");
			assertThat(rawSaved.getPageNo()).isEqualTo(2);
			assertThat(rawSaved.getSuccessYn()).isEqualTo("Y");

			// 원본을 저장하기 전에 서버가 종료된 요청은 실패로 조회한다.
			assertThat(mapper.findLastRequest("E5").getSuccessYn()).isEqualTo("N");

			// 요청 이력이 없는 실행은 null이다.
			assertThat(mapper.findLastRequest("E3")).isNull();
		}
	}
}

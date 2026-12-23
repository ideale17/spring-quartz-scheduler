package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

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

import com.kji.scheduler.dto.LinkedExternalApiDto;

class TransformAutoConfigMapperTest {

	@Test
	void listsOnlyEnabledApisLinkedToRuleOrderedByName() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/TransformAutoConfigMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}

		try (SqlSession session = new SqlSessionFactoryBuilder().build(configuration).openSession()) {
			try (Statement statement = session.getConnection().createStatement()) {
				statement.execute("""
						CREATE TABLE SCHED_EXTERNAL_API (EXTERNAL_API_ID BIGINT PRIMARY KEY, API_NAME VARCHAR(50), ENABLED CHAR(1));
						CREATE TABLE SCHED_TRANSFORM_AUTO_CONFIG (
						    AUTO_CONFIG_ID BIGINT PRIMARY KEY, EXTERNAL_API_ID BIGINT, TRANSFORM_RULE_ID BIGINT, ENABLED CHAR(1)
						);
						INSERT INTO SCHED_EXTERNAL_API VALUES
						    (1, 'tradeApi_seoul', 'Y'), (2, 'tradeApi_metro', 'Y'), (3, 'tradeApi_old', 'N'),
						    (4, 'tradeApi_paused', 'Y'), (5, 'weatherApi', 'Y');
						INSERT INTO SCHED_TRANSFORM_AUTO_CONFIG VALUES
						    (1, 1, 10, 'Y'), (2, 2, 10, 'Y'), (3, 3, 10, 'Y'), (4, 4, 10, 'N'), (5, 5, 20, 'Y');
						""");
			}

			TransformAutoConfigMapper mapper = session.getMapper(TransformAutoConfigMapper.class);

			// 미사용 API(3), 미사용 연결(4), 다른 규칙의 API(5)는 제외한다.
			assertThat(mapper.findLinkedExternalApiList(10L))
					.extracting(LinkedExternalApiDto::getExternalApiId, LinkedExternalApiDto::getApiName)
					.containsExactly(
							tuple(2L, "tradeApi_metro"),
							tuple(1L, "tradeApi_seoul"));

			assertThat(mapper.findLinkedExternalApiList(99L)).isEmpty();
		}
	}
}

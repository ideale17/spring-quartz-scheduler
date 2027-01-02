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

import com.kji.scheduler.dto.ExternalApiDto;
import com.kji.scheduler.dto.ExternalApiSearchDto;

class ExternalApiMapperTest {

	private Connection keepAlive;
	private SqlSession session;
	private ExternalApiMapper mapper;

	@BeforeEach
	void setUp() throws Exception {
		String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL";
		keepAlive = DriverManager.getConnection(url, "sa", "");

		try (Statement statement = keepAlive.createStatement()) {
			statement.execute("""
					CREATE TABLE SCHED_EXTERNAL_API (
					    EXTERNAL_API_ID BIGINT PRIMARY KEY, API_NAME VARCHAR(100), API_URL VARCHAR(1000),
					    HTTP_METHOD VARCHAR(10), ENABLED CHAR(1), DESCRIPTION VARCHAR(500),
					    CREATED_AT TIMESTAMP, UPDATED_AT TIMESTAMP
					);
					INSERT INTO SCHED_EXTERNAL_API (EXTERNAL_API_ID, API_NAME, API_URL, HTTP_METHOD, ENABLED) VALUES
					    (1, 'apartmentTradeApi_seoul', 'https://example.com/1', 'GET', 'Y'),
					    (2, 'apartmentTradeApi_metro', 'https://example.com/2', 'GET', 'N'),
					    (3, 'officetelTradeApi_seoul', 'https://example.com/3', 'GET', 'Y'),
					    (4, 'weatherApi', 'https://example.com/4', 'POST', 'Y'),
					    (5, 'exchangeRateApi', 'https://example.com/5', 'GET', 'Y');
					""");
		}

		UnpooledDataSource dataSource = new UnpooledDataSource("org.h2.Driver", url, "sa", "");
		Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/ExternalApiMapper.xml";
		try (InputStream input = Resources.getResourceAsStream(resource)) {
			new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
		}
		session = new SqlSessionFactoryBuilder().build(configuration).openSession();
		mapper = session.getMapper(ExternalApiMapper.class);
	}

	@AfterEach
	void tearDown() throws Exception {
		session.close();
		keepAlive.close();
	}

	@Test
	void pagesNewestFirstAndKeepsTotalCount() {
		ExternalApiSearchDto search = new ExternalApiSearchDto();
		search.setSize(2);
		assertThat(findPageIds(search)).containsExactly(5L, 4L);

		search.setPage(3);
		assertThat(findPageIds(search)).containsExactly(1L);
		assertThat(mapper.countExternalApi(search)).isEqualTo(5);
	}

	@Test
	void appliesSameConditionsToPageAndCount() {
		ExternalApiSearchDto search = new ExternalApiSearchDto();
		search.setApiName("TRADEapi");
		assertThat(findPageIds(search)).containsExactly(3L, 2L, 1L);

		search.setHttpMethod("GET");
		search.setEnabled("Y");
		search.setSize(1);
		assertThat(findPageIds(search)).containsExactly(3L);
		assertThat(mapper.countExternalApi(search)).isEqualTo(2);

		search.setHttpMethod("POST");
		assertThat(findPageIds(search)).isEmpty();
		assertThat(mapper.countExternalApi(search)).isZero();
	}

	@Test
	void fullListIgnoresPaging() {
		ExternalApiSearchDto search = new ExternalApiSearchDto();
		search.setPage(2);
		search.setSize(2);

		assertThat(mapper.findExternalApiList(search)).extracting(ExternalApiDto::getExternalApiId)
				.containsExactly(5L, 4L, 3L, 2L, 1L);
	}

	private List<Long> findPageIds(ExternalApiSearchDto search) {
		return mapper.findExternalApiPage(search).stream().map(ExternalApiDto::getExternalApiId).toList();
	}
}

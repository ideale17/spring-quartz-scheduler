package com.kji.scheduler.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.sql.Statement;
import java.time.LocalDate;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "REAL_ESTATE_TEST_JDBC_URL", matches = "jdbc:postgresql:.*")
class RealEstateAnalysisMapperTest {
	@Test
	void aggregatesOnlyMonthsWithMatchingTradeRows() throws Exception {
		var dataSource = new UnpooledDataSource("org.postgresql.Driver",
				System.getenv("REAL_ESTATE_TEST_JDBC_URL"), "postgres", "");
		var configuration = new Configuration(new Environment("postgres-test", new JdbcTransactionFactory(), dataSource));
		configuration.setMapUnderscoreToCamelCase(true);
		String resource = "mapper/RealEstateAnalysisMapper.xml";
		try (InputStream xml = getClass().getClassLoader().getResourceAsStream(resource)) {
			new XMLMapperBuilder(xml, configuration, resource, configuration.getSqlFragments()).parse();
		}

		try (var session = new SqlSessionFactoryBuilder().build(configuration).openSession();
				Statement sql = session.getConnection().createStatement()) {
			// 전용 테스트 DB에서 실거래 테이블만 생성하고 종료 시 롤백한다.
			sql.execute("""
					CREATE TABLE public.real_estate_sale_trade (
						sgg_cd text, contract_date date, price_10k_krw bigint, exclu_use_ar numeric,
						cdeal_date date, cdeal_type text, created_at timestamp
					);
					INSERT INTO public.real_estate_sale_trade VALUES
						('11680', '2026-09-30', 99999, 50, NULL, NULL, '2026-11-01'),
						('11680', '2026-10-01', 10000, 50, NULL, NULL, '2026-11-01'),
						('11680', '2026-10-31', 15000, 50, NULL, NULL, '2026-11-02'),
						('11680', '2026-10-16', 10000, NULL, NULL, NULL, '2026-11-03'),
						('11680', '2026-10-16', 99999, 50, NULL, ' O ', '2026-11-03'),
						('11500', '2026-10-17', 99999, 50, NULL, NULL, '2026-11-03'),
						('11680', '2026-11-17', 99999, 50, '2026-11-20', NULL, '2026-11-25'),
						('11680', '2027-01-01', 99999, 50, NULL, NULL, '2027-01-15');
					""");

			var months = session.getMapper(RealEstateAnalysisMapper.class)
					.findMonthlyMetrics("11680", LocalDate.parse("2026-10-01"), LocalDate.parse("2026-12-01"));

			assertThat(months).extracting(row -> row.getContractMonth())
					.containsExactly(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-11-01"));
			assertThat(months.get(0).getTradeCount()).isEqualTo(3L);
			assertThat(months.get(0).getPriceSampleCount()).isEqualTo(2L);
			assertThat(months.get(0).getMedianPricePerSquareMeter()).isEqualByComparingTo("250");
			assertThat(months.get(0).getLoadedAt()).isEqualTo("2026-11-03T00:00:00");
			assertThat(months.get(0).getCollectedAt()).isNull();
			assertThat(months.get(1).getTradeCount()).isZero();
			assertThat(months.get(1).getMedianPricePerSquareMeter()).isNull();
			assertThat(session.getMapper(RealEstateAnalysisMapper.class)
					.findMonthlyMetrics("11680", LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-01"))).isEmpty();
			session.rollback(true);
		}
	}
}

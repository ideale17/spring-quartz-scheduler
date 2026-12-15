package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.kji.scheduler.dto.AnalysisTargetTableDto;
import com.kji.scheduler.mapper.AnalysisModelMapper;

class AnalysisTargetTablePolicyTest {

	private final AnalysisModelMapper mapper = mock(AnalysisModelMapper.class);

	@Test
	void listsOnlyTablesWithPlainLowercaseNames() {
		when(mapper.findLoadTargetTables(List.of("public", "mart"), null, null))
				.thenReturn(List.of(table("public", "real_estate_sale_trade"), table("mart", "Weird Name")));

		AnalysisTargetTablePolicy policy = new AnalysisTargetTablePolicy(mapper, List.of(" Public ", "mart", "public", "bad-name"));

		assertThat(policy.findTargetTables())
				.extracting(AnalysisTargetTableDto::getTargetTable)
				.containsExactly("real_estate_sale_trade");
	}

	@Test
	void allowsOnlyTablesFoundInAllowedSchemas() {
		when(mapper.findLoadTargetTables(List.of("public"), "public", "real_estate_sale_trade"))
				.thenReturn(List.of(table("public", "real_estate_sale_trade")));

		AnalysisTargetTablePolicy policy = new AnalysisTargetTablePolicy(mapper, List.of("public"));

		assertThatCode(() -> policy.validate("public", "real_estate_sale_trade")).doesNotThrowAnyException();
		// 적재 관리 컬럼이 없는 테이블은 조회되지 않는다.
		assertThatThrownBy(() -> policy.validate("public", "sched_external_api"))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void rejectsOtherSchemasAndInvalidNamesWithoutQuerying() {
		AnalysisTargetTablePolicy policy = new AnalysisTargetTablePolicy(mapper, List.of("public"));

		assertThatThrownBy(() -> policy.validate("pg_catalog", "pg_class")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> policy.validate("public", "x\"; DROP TABLE y; --")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> policy.validate(null, "t")).isInstanceOf(IllegalArgumentException.class);
		verify(mapper, never()).findLoadTargetTables(anyList(), any(), any());
	}

	@Test
	void quotesQualifiedName() {
		assertThat(AnalysisTargetTablePolicy.qualifiedName("public", "real_estate_sale_trade"))
				.isEqualTo("\"public\".\"real_estate_sale_trade\"");
		assertThat(AnalysisTargetTablePolicy.quoteIdentifier("a\"b")).isEqualTo("\"a\"\"b\"");
	}

	private AnalysisTargetTableDto table(String schema, String name) {
		AnalysisTargetTableDto table = new AnalysisTargetTableDto();
		table.setTargetSchema(schema);
		table.setTargetTable(name);
		return table;
	}
}

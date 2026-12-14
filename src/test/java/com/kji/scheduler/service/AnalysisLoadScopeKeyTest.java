package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.kji.scheduler.dto.AnalysisLoadRequestParamDto;

class AnalysisLoadScopeKeyTest {

	@Test
	void buildsKeyInNameOrderUsingFirstValue() {
		List<AnalysisLoadRequestParamDto> params = List.of(
				param("QUERY", "serviceKey", "secret"),
				param("QUERY", "LAWD_CD", "11110"),
				param("QUERY", "DEAL_YMD", "202401"),
				param("HEADER", "LAWD_CD", "ignored"));

		assertThat(AnalysisLoadExecutionService.buildScopeKey(List.of("LAWD_CD", "DEAL_YMD"), params))
				.isEqualTo("{\"DEAL_YMD\":\"202401\",\"LAWD_CD\":\"11110\"}");
	}

	@Test
	void escapesDelimitersAndNullsSoDifferentScopesNeverCollide() {
		String joined = AnalysisLoadExecutionService.buildScopeKey(
				List.of("A"), List.of(param("QUERY", "A", "x\",\"B\":\"y")));
		String separate = AnalysisLoadExecutionService.buildScopeKey(
				List.of("A", "B"), List.of(param("QUERY", "A", "x"), param("QUERY", "B", "y")));

		assertThat(joined).isEqualTo("{\"A\":\"x\\\",\\\"B\\\":\\\"y\"}");
		assertThat(separate).isEqualTo("{\"A\":\"x\",\"B\":\"y\"}");
		assertThat(AnalysisLoadExecutionService.buildScopeKey(List.of("A"), List.of(param("QUERY", "A", null))))
				.isEqualTo("{\"A\":null}");
	}

	@Test
	void hashesKeyAsLowercaseSha256Hex() {
		assertThat(AnalysisLoadExecutionService.hashScopeKey("abc"))
				.isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
	}

	@Test
	void failsWhenScopeParamIsMissing() {
		assertThatThrownBy(() -> AnalysisLoadExecutionService.buildScopeKey(
				List.of("LAWD_CD"), List.of(param("QUERY", "DEAL_YMD", "202401"))))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("LAWD_CD");
	}

	private AnalysisLoadRequestParamDto param(String location, String name, String value) {
		AnalysisLoadRequestParamDto param = new AnalysisLoadRequestParamDto();
		param.setParamLocation(location);
		param.setParamName(name);
		param.setParamValue(value);
		return param;
	}
}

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
				.isEqualTo("DEAL_YMD=202401|LAWD_CD=11110");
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

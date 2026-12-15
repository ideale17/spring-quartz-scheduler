package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kji.scheduler.dto.AnalysisModelDto;
import com.kji.scheduler.mapper.AnalysisModelMapper;
import com.kji.scheduler.mapper.TransformRuleMapper;

class AnalysisModelLoadStrategyTest {

	private final AnalysisModelService service = new AnalysisModelService(
			mock(AnalysisModelMapper.class), mock(TransformRuleMapper.class), new ObjectMapper(),
			mock(AnalysisTargetTablePolicy.class));

	@Test
	void defaultsToAppendAndDropsScopeParams() {
		AnalysisModelDto model = model(null, "LAWD_CD");

		service.validateLoadStrategy(model);

		assertThat(model.getLoadStrategy()).isEqualTo("APPEND");
		assertThat(model.getScopeParams()).isEmpty();
	}

	@Test
	void normalizesReplaceScopeParams() {
		AnalysisModelDto model = model("replace_scope", " LAWD_CD ", "", "DEAL_YMD", "LAWD_CD", null);

		service.validateLoadStrategy(model);

		assertThat(model.getLoadStrategy()).isEqualTo("REPLACE_SCOPE");
		assertThat(model.getScopeParams()).containsExactly("LAWD_CD", "DEAL_YMD");
	}

	@Test
	void rejectsReplaceScopeWithoutParams() {
		assertThatThrownBy(() -> service.validateLoadStrategy(model("REPLACE_SCOPE", " ")))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void rejectsUnknownStrategyAndInvalidParamName() {
		assertThatThrownBy(() -> service.validateLoadStrategy(model("UPSERT", "LAWD_CD")))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> service.validateLoadStrategy(model("REPLACE_SCOPE", "LAWD CD")))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private AnalysisModelDto model(String loadStrategy, String... scopeParams) {
		AnalysisModelDto model = new AnalysisModelDto();
		model.setLoadStrategy(loadStrategy);
		model.setScopeParams(new ArrayList<>(Arrays.asList(scopeParams)));
		return model;
	}
}

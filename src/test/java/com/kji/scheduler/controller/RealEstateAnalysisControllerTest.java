package com.kji.scheduler.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kji.scheduler.dto.RealEstateMonthlyMetricDto;
import com.kji.scheduler.mapper.RealEstateAnalysisMapper;
import com.kji.scheduler.service.OpenAiAnalysisClient;
import com.kji.scheduler.service.RealEstateAnalysisService;

class RealEstateAnalysisControllerTest {

	@Test
	void checksSummaryKeyBeforeCallingAiAndCanRetryAfterFailure() throws Exception {
		var objectMapper = new ObjectMapper().findAndRegisterModules();
		var mapper = mock(RealEstateAnalysisMapper.class);
		var aiClient = mock(OpenAiAnalysisClient.class);
		var service = new RealEstateAnalysisService(mapper, objectMapper, aiClient);
		var mvc = MockMvcBuilders.standaloneSetup(new RealEstateAnalysisController(service)).build();
		var contractMonth = LocalDate.of(2024, 1, 1);
		var month = new RealEstateMonthlyMetricDto();
		month.setContractMonth(contractMonth);
		month.setTradeCount(12L);
		when(mapper.findMonthlyMetrics("11680", contractMonth, contractMonth)).thenReturn(List.of(month));

		var summaryResponse = mvc.perform(get("/ai-analysis/real-estate/summary")
				.param("sggCd", "11680").param("startMonth", "2024-01").param("endMonth", "2024-01"))
				.andExpect(status().isOk()).andReturn().getResponse();
		var request = objectMapper.createObjectNode();
		request.putObject("filters").put("sggCd", "11680").put("startMonth", "2024-01").put("endMonth", "2024-01");
		request.put("summaryKey", "0".repeat(64));
		mvc.perform(post("/ai-analysis/real-estate/explain").contentType(MediaType.APPLICATION_JSON)
				.content(request.toString())).andExpect(status().isConflict());
		verifyNoInteractions(aiClient);

		request.put("summaryKey", objectMapper.readTree(summaryResponse.getContentAsByteArray()).path("summaryKey").asText());
		when(aiClient.generateStructuredOutput(anyString(), anyString(), eq("real_estate_explanation"), any()))
				.thenReturn(objectMapper.readTree("""
						{"summary":"월별 해설","tradeVolumeTrend":"거래량 감소","priceTrend":"가격 상승",
						 "combinedInterpretation":"방향이 엇갈림","limitations":" "}
						"""), objectMapper.readTree("""
						{"summary":"월별 해설","tradeVolumeTrend":"거래량 감소","priceTrend":"가격 상승",
						 "combinedInterpretation":"방향이 엇갈림","limitations":"표본 부족"}
						"""));
		when(aiClient.getModel()).thenReturn("test-model");
		mvc.perform(post("/ai-analysis/real-estate/explain").contentType(MediaType.APPLICATION_JSON)
				.content(request.toString())).andExpect(status().isServiceUnavailable());
		mvc.perform(post("/ai-analysis/real-estate/explain").contentType(MediaType.APPLICATION_JSON)
				.content(request.toString())).andExpect(status().isOk())
				.andExpect(content().json("""
						{"answer":"월별 해설\\n\\n거래량 흐름\\n거래량 감소\\n\\n가격 흐름\\n가격 상승\\n\\n함께 읽을 점\\n방향이 엇갈림\\n\\n해석 제한\\n표본 부족",
						 "model":"test-model"}
						""", JsonCompareMode.STRICT));
		verify(mapper, times(4)).findMonthlyMetrics("11680", contractMonth, contractMonth);
	}
}

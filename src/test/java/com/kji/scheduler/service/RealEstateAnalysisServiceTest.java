package com.kji.scheduler.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kji.scheduler.dto.RealEstateAnalysisSearchDto;
import com.kji.scheduler.dto.RealEstateMonthlyMetricDto;
import com.kji.scheduler.mapper.RealEstateAnalysisMapper;

class RealEstateAnalysisServiceTest {
	private final RealEstateAnalysisMapper mapper = mock(RealEstateAnalysisMapper.class);
	private final RealEstateAnalysisService service = new RealEstateAnalysisService(
			mapper, new ObjectMapper().findAndRegisterModules(), mock(OpenAiAnalysisClient.class));

	@Test
	void comparesOnlyConfirmedMonthsAndSuppressesSmallPriceSamples() {
		var current = YearMonth.now(ZoneId.of("Asia/Seoul"));
		var start = current.minusMonths(5);
		RealEstateAnalysisSearchDto filters = filters(start.toString(), current.toString());
		var first = month(start, 12L, 9L, "2000");
		var second = month(start.plusMonths(1), 15L, 10L, "2100");
		var third = month(start.plusMonths(2), 20L, 10L, "2200");
		var zero = month(start.plusMonths(4), 0L, 0L, null);
		var recent = month(current, 12L, 12L, "2300");
		when(mapper.findMonthlyMetrics("11680", start.atDay(1), current.atDay(1)))
				.thenReturn(List.of(first, second, third, zero, recent));

		var summary = service.getSummary(filters);

		assertThat(second.isProvisional()).isFalse();
		assertThat(second.getTradeCountChange()).isEqualTo(3L);
		assertThat(second.getMedianPriceChange()).isNull();
		assertThat(third.getMedianPriceChange()).isEqualByComparingTo("100");
		assertThat(summary.getMonths()).hasSize(6);
		var missing = summary.getMonths().get(3);
		assertThat(missing.getContractMonth()).isEqualTo(start.plusMonths(3).atDay(1));
		assertThat(missing.getTradeCount()).isNull();
		assertThat(missing.getLoadedAt()).isNull();
		assertThat(zero.getTradeCount()).isZero();
		assertThat(zero.getTradeCountChange()).isNull();
		assertThat(recent.isProvisional()).isTrue();
		assertThat(recent.getTradeCountChange()).isNull();
		assertThat(service.getSummary(filters).getSummaryKey()).isEqualTo(summary.getSummaryKey());
		recent.setTradeCount(13L);
		assertThat(service.getSummary(filters).getSummaryKey()).isNotEqualTo(summary.getSummaryKey());
	}

	@Test
	void fillsEveryMonthAcrossYearsWhenThereAreNoTradeRows() {
		var start = YearMonth.of(2025, 12);
		var end = YearMonth.of(2026, 2);
		when(mapper.findMonthlyMetrics("11680", start.atDay(1), end.atDay(1))).thenReturn(List.of());

		var summary = service.getSummary(filters(start.toString(), end.toString()));

		assertThat(summary.getMonths()).extracting(RealEstateMonthlyMetricDto::getContractMonth)
				.containsExactly(start.atDay(1), start.plusMonths(1).atDay(1), end.atDay(1));
		assertThat(summary.getMonths()).allSatisfy(month -> {
			assertThat(month.getTradeCount()).isNull();
			assertThat(month.getTradeCountChange()).isNull();
		});
	}

	@Test
	void rejectsInvalidOrExcessiveMonthRangeBeforeQuerying() {
		assertThatThrownBy(() -> service.getSummary(filters("2026-13", "2026-12")))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> service.getSummary(filters("2024-01", "2026-01")))
				.isInstanceOf(IllegalArgumentException.class);
		verifyNoInteractions(mapper);
	}

	private RealEstateAnalysisSearchDto filters(String start, String end) {
		var filters = new RealEstateAnalysisSearchDto();
		filters.setSggCd("11680");
		filters.setStartMonth(start);
		filters.setEndMonth(end);
		return filters;
	}

	private RealEstateMonthlyMetricDto month(YearMonth month, Long count, Long sample, String median) {
		var row = new RealEstateMonthlyMetricDto();
		row.setContractMonth(month.atDay(1));
		row.setTradeCount(count);
		row.setPriceSampleCount(sample);
		row.setMedianPricePerSquareMeter(median == null ? null : new BigDecimal(median));
		return row;
	}
}

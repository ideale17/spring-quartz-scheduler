package com.kji.scheduler.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class RealEstateAnalysisSummaryDto {
	private final RealEstateAnalysisSearchDto filters;
	private final List<RealEstateMonthlyMetricDto> months;
	private final String summaryKey;
}

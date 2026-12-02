package com.kji.scheduler.dto;

import lombok.Data;

@Data
public class RealEstateAnalysisExplainRequestDto {
	private RealEstateAnalysisSearchDto filters;
	private String summaryKey;
}

package com.kji.scheduler.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import lombok.Data;

@Data
public class RealEstateMonthlyMetricDto {
	private LocalDate contractMonth;
	private LocalDateTime collectedAt;
	private LocalDateTime loadedAt;
	private Long tradeCount;
	private Long priceSampleCount;
	private BigDecimal medianPricePerSquareMeter;
	private boolean provisional;
	private Long tradeCountChange;
	private BigDecimal medianPriceChange;
}

package com.kji.scheduler.mapper;

import java.time.LocalDate;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.kji.scheduler.dto.RealEstateMonthlyMetricDto;

@Mapper
public interface RealEstateAnalysisMapper {
	/**
	 * 시군구와 계약월 범위에 해당하는 실거래 데이터를 계약월별로 집계한다.
	 *
	 * @param sggCd 법정동 시군구 코드
	 * @param startMonth 시작 계약월의 첫날
	 * @param endMonth 조회에 포함할 마지막 계약월의 첫날
	 * @return 적재 행이 있는 계약월의 집계 목록
	 */
	List<RealEstateMonthlyMetricDto> findMonthlyMetrics(@Param("sggCd") String sggCd,
			@Param("startMonth") LocalDate startMonth, @Param("endMonth") LocalDate endMonth);
}

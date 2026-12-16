package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 적재 범위 키를 만들 때 사용하는 원본 요청 파라미터 한 건을 담는다.
 */
@Data
public class AnalysisLoadRequestParamDto {
	
	private String paramLocation;
	private String paramName;
	private String paramValue;
	
}

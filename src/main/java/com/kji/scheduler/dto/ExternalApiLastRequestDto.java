package com.kji.scheduler.dto;

import lombok.Data;

/**
 * External API 실행에서 마지막으로 요청한 조합과 페이지, 성공 여부를 담는다.
 */
@Data
public class ExternalApiLastRequestDto {
	
	private Integer combinationNo;
	private Integer pageNo;
	
	// 호출 시도 중 하나라도 성공했는지 여부(Y/N)
	private String successYn;
	
}

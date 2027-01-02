
package com.kji.scheduler.dto;

import lombok.Data;

/**
 * External API 목록 검색조건과 페이징 정보를 담는다.
 */
@Data
public class ExternalApiSearchDto {
	
	private String apiName;
	private String httpMethod;
	private String enabled;
	
	private int page = 1;
	private int size = 10;
	
	public long getOffset() {
		return (page - 1L) * size;
	}
	
}

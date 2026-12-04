package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 가공 실행 이력 검색조건과 페이징 정보를 담는다.
 */
@Data
public class TransformExecutionHistorySearchDto {
	private String status;
	private Long externalApiId;
	private Long rawDataId;
	private int page = 1;
	private int size = 10;

	public long getOffset() {
		return ((long) page - 1) * size;
	}
}

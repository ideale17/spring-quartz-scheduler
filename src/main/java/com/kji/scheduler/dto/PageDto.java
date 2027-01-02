package com.kji.scheduler.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * 목록 조회 결과와 페이징 정보를 담는 공통 응답이다.
 *
 * @param <T> 목록에 담는 데이터 타입
 */
@Data
@AllArgsConstructor
public class PageDto<T> {
	
	private List<T> content;
	private long totalCount;
	private int page;
	private int size;
	
}

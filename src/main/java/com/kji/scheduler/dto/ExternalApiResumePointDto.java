package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 실패한 External API 실행을 이어서 실행할 시작 지점을 담는다.
 */
@Data
public class ExternalApiResumePointDto {
	
	// 이어서 실행할 첫 파라미터 조합 순번
	private Integer combinationNo;
	
	// 첫 조합의 시작 페이지 번호. 페이징 미사용 또는 설정된 시작 페이지부터 실행하면 null
	private Integer pageNo;
	
	// 최초 실행 기준 전체 파라미터 조합 수
	private Integer totalCombinationCount;
	
	// 이어서 실행할 조합 수
	private Integer remainingCombinationCount;
	
	// 이미 다른 실행으로 재처리했는지 여부(Y/N)
	private String reprocessedYn;
	
}

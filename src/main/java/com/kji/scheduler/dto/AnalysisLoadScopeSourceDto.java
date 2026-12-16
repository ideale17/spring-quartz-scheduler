package com.kji.scheduler.dto;

import java.time.LocalDateTime;

import lombok.Data;

/**
 * 같은 범위로 적재에 성공한 적재 단위 한 건과 실행 묶음 정보를 담는다.
 */
@Data
public class AnalysisLoadScopeSourceDto {
	
	private Long analysisLoadSourceId;
	private String scopeChainId;
	private LocalDateTime chainStartedAt;
	
}

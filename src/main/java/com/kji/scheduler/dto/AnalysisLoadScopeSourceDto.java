package com.kji.scheduler.dto;

import java.time.LocalDateTime;

import lombok.Data;

/**
 * 같은 범위로 적재된 적재 단위 한 건과 실행 묶음 정보를 담는다.
 */
@Data
public class AnalysisLoadScopeSourceDto {
	
	private Long analysisLoadSourceId;
	private Long rawDataId;
	private String status;
	private String scopeChainId;
	private LocalDateTime chainStartedAt;
	private Integer combinationNo;
	
}

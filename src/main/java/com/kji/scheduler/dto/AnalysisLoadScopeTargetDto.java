package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 같은 범위에 교체 대상 적재가 남아 있는 모델과 범위 키를 담는다.
 */
@Data
public class AnalysisLoadScopeTargetDto {
	
	private Long analysisModelId;
	private String scopeHash;
	private String scopeKey;
	
}

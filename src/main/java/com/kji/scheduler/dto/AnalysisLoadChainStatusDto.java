package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 실행 묶음(최초 실행 + 이어서 실행)의 수집, 적재 현황을 담는다.
 */
@Data
public class AnalysisLoadChainStatusDto {
	
	/** 묶음에서 성공한 실행 수 */
	private int successExecutionCount;
	
	/** 묶음이 받은 원본 수 */
	private int receivedCount;
	
	/** 그중 이 모델로 적재에 성공한 원본 수 */
	private int loadedCount;
	
}

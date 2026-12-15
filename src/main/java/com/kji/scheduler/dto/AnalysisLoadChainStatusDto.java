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
	
	/**
	 * 묶음이 범위를 끝까지 받았고, 받은 원본을 모두 적재했는지 확인한다.
	 *
	 * @return 성공한 실행이 있고 받은 원본 수와 적재한 원본 수가 같으면 true
	 */
	public boolean isComplete() {
		return successExecutionCount > 0 && receivedCount == loadedCount;
	}
	
}

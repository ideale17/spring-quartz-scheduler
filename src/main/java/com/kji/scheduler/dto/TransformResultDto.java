package com.kji.scheduler.dto;

import lombok.Data;

/**
 * 저장할 가공 결과와 생성된 가공 결과 식별자를 담는다.
 */
@Data
public class TransformResultDto {

	private Long transformResultId;
	private Long transformTaskId;
	private String resultData;
}

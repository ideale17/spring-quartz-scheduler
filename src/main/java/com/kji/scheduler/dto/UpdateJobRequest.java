package com.kji.scheduler.dto;

import java.util.Map;

import lombok.Data;

/**
 * Quartz Job의 스케줄 수정 요청 정보를 담는다.
 */
@Data
public class UpdateJobRequest {
	
    private String jobName;
    private String jobGroup = "default";
    private String description;  // Job 설명 (최대 250자, null이면 기존 설명 유지)
    private ScheduleType scheduleType;
    private String scheduleExpr;
    private MisfirePolicy misfirePolicy = MisfirePolicy.SMART_POLICY;
    
    private Map<String, Object> params;  // 동적 JobDataMap
}

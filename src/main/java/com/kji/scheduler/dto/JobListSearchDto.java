package com.kji.scheduler.dto;

import lombok.Data;

/**
 * Job 목록 조회를 위한 검색 조건과 페이징 정보를 담는다.
 */
@Data
public class JobListSearchDto {

    private String jobName;
    private String jobGroup;
    private String triggerState;	// 화면에 표시하는 상태 (NORMAL, PAUSED, BLOCKED, COMPLETE, ERROR, NONE)
    
    private int page = 1;
    private int size = 10;

    public int getOffset() {
        return (page - 1) * size;
    }
    
}

package com.kji.scheduler.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * Job 목록의 페이징 조회 결과와 그룹 선택 목록을 담는다.
 */
@Data
@AllArgsConstructor
public class JobListPageDto {

    private List<JobInfoDto> content;
    private long totalCount;
    private int page;
    private int size;
    private List<String> jobGroups;	// 조회 조건과 관계없이 등록된 전체 그룹
    
}

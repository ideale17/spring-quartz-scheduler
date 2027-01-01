package com.kji.scheduler.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * Job 실행 이력의 페이징 조회 결과와 그룹 선택 목록을 담는다.
 */
@Data
@AllArgsConstructor
public class JobHistoryPageDto {

    private List<JobHistoryDto> content;
    private long totalCount;
    private int page;
    private int size;
    private List<String> jobGroups;	// 조회 조건과 관계없이 실행 이력에 있는 전체 그룹
    
}
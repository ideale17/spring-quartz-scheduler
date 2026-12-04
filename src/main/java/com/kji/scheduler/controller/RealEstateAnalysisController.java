package com.kji.scheduler.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.kji.scheduler.dto.RealEstateAnalysisExplainRequestDto;
import com.kji.scheduler.dto.RealEstateAnalysisSearchDto;
import com.kji.scheduler.dto.RealEstateAnalysisSummaryDto;
import com.kji.scheduler.dto.RealEstateExplainResponseDto;
import com.kji.scheduler.service.RealEstateAnalysisService;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping("/ai-analysis/real-estate")
public class RealEstateAnalysisController {
	
	private final RealEstateAnalysisService service;
	
	public RealEstateAnalysisController(RealEstateAnalysisService service) {
		this.service = service;
	}
	
	/**
	 * 시군구와 계약월 범위에 해당하는 월별 실거래 집계를 조회한다.
	 *
	 * @param filters 실거래 검색조건
	 * @return 월별 집계와 집계 식별자 또는 입력 오류를 담은 HTTP 응답
	 */
	@GetMapping("/summary")
	public ResponseEntity<?> getSummary(RealEstateAnalysisSearchDto filters) {
		
		try {
			
			RealEstateAnalysisSummaryDto realEstateAnalysisSummaryDto = service.getSummary(filters);
			
			return ResponseEntity.ok(realEstateAnalysisSummaryDto);
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(e.getMessage());
		}
		
	}
	
	/**
	 * 현재 집계가 화면에서 조회한 집계와 일치하는지 확인한 뒤 AI 해설을 요청한다.
	 *
	 * @param request 기존 조회 조건과 집계 식별자
	 * @return AI 해설, 집계 변경 또는 해설 실패를 담은 HTTP 응답
	 */
	@PostMapping("/explain")
	public ResponseEntity<?> explain(@RequestBody RealEstateAnalysisExplainRequestDto request) {
		
		try {
			
			if (request.getSummaryKey() == null || !request.getSummaryKey().matches("[a-f0-9]{64}")) {
				throw new IllegalArgumentException("월별 집계 조회 후 해설을 요청해주세요.");
			}
			
			RealEstateAnalysisSummaryDto summary = service.getSummary(request.getFilters());
			
			if (!summary.getSummaryKey().equals(request.getSummaryKey())) {
				return ResponseEntity.status(HttpStatus.CONFLICT).body("집계 결과가 변경되었습니다. 다시 조회해주세요.");
			}
			
			RealEstateExplainResponseDto realEstateExplainResponseDto = service.explain(summary);
			
			return ResponseEntity.ok(realEstateExplainResponseDto);
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(e.getMessage());
		} catch (IllegalStateException e) {
			log.warn("아파트 매매 AI 해설 요청 실패", e);
			return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("AI 해설을 생성하지 못했습니다. 잠시 후 다시 시도해주세요.");
		}
	}
	
}

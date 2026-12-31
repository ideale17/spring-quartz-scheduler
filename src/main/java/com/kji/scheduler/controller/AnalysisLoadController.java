package com.kji.scheduler.controller;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.kji.scheduler.dto.AnalysisLoadHistorySearchDto;
import com.kji.scheduler.dto.AnalysisLoadRequestDto;
import com.kji.scheduler.dto.AnalysisLoadResultSearchDto;
import com.kji.scheduler.dto.AnalysisLoadSearchDto;
import com.kji.scheduler.service.AnalysisLoadResultService;
import com.kji.scheduler.service.AnalysisLoadService;

@RestController
@RequestMapping("/analysis-load")
public class AnalysisLoadController {
	
	private final AnalysisLoadService analysisLoadService;
	private final AnalysisLoadResultService analysisLoadResultService;
	
	public AnalysisLoadController(
			AnalysisLoadService analysisLoadService,
			AnalysisLoadResultService analysisLoadResultService) {
		this.analysisLoadService = analysisLoadService;
		this.analysisLoadResultService = analysisLoadResultService;
	}
	
	/**
	 * 선택한 적재 모델의 대상 테이블에 저장된 데이터를 조회한다.
	 */
	@GetMapping("/results")
	public ResponseEntity<?> getAnalysisLoadResults(AnalysisLoadResultSearchDto searchDto) {
		
		try {
			// 1. 적재 결과 목록을 조회한다.
			return ResponseEntity.ok(analysisLoadResultService.getAnalysisLoadResults(searchDto));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("적재 데이터 조회에 실패했습니다.");
		}
	}
	
	/**
	 * 적재 모델 정보, 가공 결과 및 적재 상태를 조회한다.
	 */
	@GetMapping("/list")
	public ResponseEntity<?> getAnalysisLoadList(AnalysisLoadSearchDto searchDto) {
		
		try {
			// 1. 적재 대상 목록을 조회한다.
			return ResponseEntity.ok(analysisLoadService.getAnalysisLoadList(searchDto));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("데이터 적재 대상 목록 조회에 실패했습니다.");
		}
	}
	
	/**
	 * 적재 실행 이력 조회 요청을 처리한다.
	 *
	 * @param searchDto 적재 실행 이력 검색 조건
	 * @return 페이지 정보를 포함한 적재 실행 이력 또는 오류 메시지를 담은 HTTP 응답
	 */
	@GetMapping("/history")
	public ResponseEntity<?> getAnalysisLoadHistory(AnalysisLoadHistorySearchDto searchDto) {
		
		try {
			
			// 1. 검색조건과 페이징 정보로 적재 실행 이력을 조회한다.
			return ResponseEntity.ok(analysisLoadService.getAnalysisLoadHistory(searchDto));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("적재 실행 이력 조회에 실패했습니다.");
		}
	}
	
	/**
	 * 가공 완료 결과를 데이터 적재 대기 작업으로 등록한다.
	 */
	@PostMapping("/add")
	public ResponseEntity<?> createAnalysisLoadSources(@RequestBody AnalysisLoadRequestDto request) {
		
		try {
			// 1. 적재 대기 작업을 등록한다.
			int count = analysisLoadService.createAnalysisLoadSources(request);
			
			// 2. 등록 건수를 반환한다.
			return ResponseEntity.ok(count);
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (DataIntegrityViolationException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body("이미 등록된 Raw Data이거나 데이터 적재 제약조건을 위반했습니다.");
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("데이터 적재 작업 등록에 실패했습니다.");
		}
	}
	
	/**
	 * 실패한 적재 작업의 재적재 요청을 처리한다.
	 *
	 * @param analysisLoadSourceId 실패한 적재 작업 식별자
	 * @return 본문 없는 성공 응답 또는 오류 메시지를 담은 HTTP 응답
	 */
	@PostMapping("/retry")
	public ResponseEntity<?> retryAnalysisLoad(@RequestParam(name = "analysisLoadSourceId") Long analysisLoadSourceId) {
		
		try {
			// 1. 실패한 작업을 적재 대기 상태로 등록한다.
			analysisLoadService.retryAnalysisLoad(analysisLoadSourceId);
			
			return ResponseEntity.ok().build();
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("재적재 작업 등록 중 오류가 발생했습니다.");
		}
	}
	
}

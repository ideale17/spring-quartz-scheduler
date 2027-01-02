package com.kji.scheduler.controller;

import java.util.List;
import java.util.Map;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.kji.scheduler.dto.ExternalApiAuthDto;
import com.kji.scheduler.dto.ExternalApiBasicDto;
import com.kji.scheduler.dto.ExternalApiCallAttemptSearchDto;
import com.kji.scheduler.dto.ExternalApiCallHistorySearchDto;
import com.kji.scheduler.dto.ExternalApiPagingDto;
import com.kji.scheduler.dto.ExternalApiParamDto;
import com.kji.scheduler.dto.ExternalApiRequestDto;
import com.kji.scheduler.dto.ExternalApiSearchDto;
import com.kji.scheduler.service.ExternalApiCallLogService;
import com.kji.scheduler.service.ExternalApiExecutionLogService;
import com.kji.scheduler.service.ExternalApiExecutionService;
import com.kji.scheduler.service.ExternalApiService;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping("/external-api")
public class ExternalApiController {
	
	private final ExternalApiService externalApiService;
	private final ExternalApiExecutionService externalApiExecutionService;
	private final ExternalApiCallLogService externalApiCallLogService;
	private final ExternalApiExecutionLogService externalApiExecutionLogService;
	
	public ExternalApiController(
			ExternalApiService externalApiService,
			ExternalApiExecutionService externalApiExecutionService,
			ExternalApiCallLogService externalApiCallLogService,
			ExternalApiExecutionLogService externalApiExecutionLogService) {

		this.externalApiService = externalApiService;
		this.externalApiExecutionService = externalApiExecutionService;
		this.externalApiCallLogService = externalApiCallLogService;
		this.externalApiExecutionLogService = externalApiExecutionLogService;
	}
	
	/**
	 * 선택 목록에 사용할 전체 External API 목록 조회 요청을 처리한다.
	 *
	 * @param searchDto External API 검색조건 (페이징 정보는 사용하지 않는다)
	 * @return External API 목록 또는 오류 메시지를 담은 HTTP 응답
	 */
	@GetMapping("/list")
	public ResponseEntity<?> getExternalApiList(ExternalApiSearchDto searchDto) {
		
		try {
			
			return ResponseEntity.ok(externalApiService.getExternalApiList(searchDto));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("External API 목록 조회 실패: " + e.getMessage());
		}
	}
	
	/**
	 * External API 목록의 페이지 단위 조회 요청을 처리한다.
	 *
	 * @param searchDto External API 검색조건과 페이징 정보
	 * @return 페이지 정보를 포함한 External API 목록 또는 오류 메시지를 담은 HTTP 응답
	 */
	@GetMapping("/page")
	public ResponseEntity<?> getExternalApiPage(ExternalApiSearchDto searchDto) {
		
		try {
			
			return ResponseEntity.ok(externalApiService.getExternalApiPage(searchDto));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("External API 목록 조회 실패: " + e.getMessage());
		}
	}
	
	/**
	 * External API 상세 정보 조회 요청을 처리한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return External API 상세 정보 또는 오류 메시지를 담은 HTTP 응답
	 */
	@GetMapping("/detail")
	public ResponseEntity<?> getExternalApi(@RequestParam(name = "externalApiId") Long externalApiId) {
		
		try {
			
			return ResponseEntity.ok(externalApiService.getExternalApiDetail(externalApiId));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("External API 조회 실패: " + e.getMessage());
		}
		
	}
	
	/**
	 * External API 페이징 설정 조회 요청을 처리한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return 페이징 설정 또는 오류 메시지를 담은 HTTP 응답
	 */
	@GetMapping("/paging")
	public ResponseEntity<?> getExternalApiPaging(@RequestParam(name = "externalApiId") Long externalApiId) {
		
		try {
			
			return ResponseEntity.ok(externalApiService.getExternalApiPaging(externalApiId));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("External API 페이징 설정 조회 실패: " + e.getMessage());
		}
		
	}
	
	/**
	 * External API 등록·수정 화면에서 사용할 실행 한도 조회 요청을 처리한다.
	 *
	 * @return 실행 1회 최대 요청 수를 담은 HTTP 응답
	 */
	@GetMapping("/limits")
	public ResponseEntity<?> getExternalApiLimits() {
		
		return ResponseEntity.ok(externalApiService.getExternalApiLimits());
		
	}
	
	/**
	 * External API 파라미터 목록 조회 요청을 처리한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return 파라미터 목록 또는 오류 메시지를 담은 HTTP 응답
	 */
	@GetMapping("/params")
	public ResponseEntity<?> getExternalApiParamList(@RequestParam(name = "externalApiId") Long externalApiId) {
		
		try {
			
			return ResponseEntity.ok(externalApiService.getExternalApiParamList(externalApiId));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("External API 파라미터 조회 실패: " + e.getMessage());
		}
		
	}
	
	/**
	 * External API 등록 요청을 처리한다.
	 *
	 * @param request External API 등록 요청 정보
	 * @return 생성된 External API 식별자 또는 오류 메시지를 담은 HTTP 응답
	 */
	@PostMapping("/add")
	public ResponseEntity<?> createExternalApi(@RequestBody ExternalApiRequestDto request) {
		
		try {
			
			// 1. External API 기본 정보와 파라미터를 등록한다.
			Long externalApiId = externalApiService.createExternalApi(request);
			
			// 2. 생성된 External API 식별자를 반환한다.
			return ResponseEntity.ok(externalApiId);
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("External API 등록 실패: " + e.getMessage());
		}
	}
	
	/**
	 * External API 기본 정보 수정 요청을 처리한다.
	 *
	 * @param externalApiId External API 식별자
	 * @param basic External API 기본 정보
	 * @return 기본 정보 수정 처리 결과를 담은 HTTP 응답
	 */
	@PutMapping("/basic")
	public ResponseEntity<?> updateExternalApiBasic(
			@RequestParam(name = "externalApiId") Long externalApiId,
			@RequestBody ExternalApiBasicDto basic) {
		
		try {
			
			// 1. External API 기본 정보를 수정한다.
			externalApiService.updateExternalApiBasic(externalApiId, basic);
			
			// 2. 수정 성공 결과를 반환한다.
			return ResponseEntity.ok("External API 기본 정보 수정 성공");
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body("External API 기본 정보 수정 실패: " + e.getMessage());
		}
	}
	
	/**
	 * External API 인증 정보 수정 요청을 처리한다.
	 *
	 * @param externalApiId External API 식별자
	 * @param auth External API 인증 정보
	 * @return 인증 정보 수정 처리 결과를 담은 HTTP 응답
	 */
	@PutMapping("/auth")
	public ResponseEntity<?> updateExternalApiAuth(
			@RequestParam(name = "externalApiId") Long externalApiId,
			@RequestBody ExternalApiAuthDto auth) {
		
		try {
			
			// 1. External API 인증 정보를 수정한다.
			externalApiService.updateExternalApiAuth(externalApiId, auth);
			
			// 2. 수정 성공 결과를 반환한다.
			return ResponseEntity.ok("External API 인증 정보 수정 성공");
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("External API 인증 정보 수정 실패: " + e.getMessage());
		}
		
	}
	
	/**
	 * External API 페이징 설정 저장 요청을 처리한다.
	 *
	 * @param externalApiId External API 식별자
	 * @param paging External API 페이징 설정
	 * @return 페이징 설정 저장 처리 결과를 담은 HTTP 응답
	 */
	@PutMapping("/paging")
	public ResponseEntity<?> saveExternalApiPaging(
			@RequestParam(name = "externalApiId") Long externalApiId,
			@RequestBody ExternalApiPagingDto paging) {
		
		try {
			
			// 1. External API 페이징 설정을 저장한다.
			externalApiService.saveExternalApiPaging(externalApiId, paging);
			
			// 2. 저장 성공 결과를 반환한다.
			return ResponseEntity.ok("External API 페이징 설정 저장 성공");
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body("External API 페이징 설정 저장 실패: " + e.getMessage());
		}
	}
	
	/**
	 * External API 파라미터 수정 요청을 처리한다.
	 *
	 * @param externalApiId External API 식별자
	 * @param params External API 파라미터 목록
	 * @return 파라미터 수정 처리 결과를 담은 HTTP 응답
	 */
	@PutMapping("/params")
	public ResponseEntity<?> updateExternalApiParams(@RequestParam(name = "externalApiId") Long externalApiId, @RequestBody List<ExternalApiParamDto> params) {
		
		try {
			
			// 1. External API 파라미터를 수정한다.
			externalApiService.updateExternalApiParams(externalApiId, params);
			
			// 2. 수정 성공 결과를 반환한다.
			return ResponseEntity.ok("External API 파라미터 수정 성공");
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("External API 파라미터 수정 실패: " + e.getMessage());
		}
	}
	
	/**
	 * External API 삭제 요청을 처리한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return External API 삭제 처리 결과를 담은 HTTP 응답
	 */
	@DeleteMapping("/delete")
	public ResponseEntity<?> deleteExternalApi(@RequestParam(name = "externalApiId") Long externalApiId) {
		
		try {
			// 1. External API와 파라미터를 삭제한다.
			externalApiService.deleteExternalApi(externalApiId);
			
			// 2. 삭제 성공 결과를 반환한다.
			return ResponseEntity.ok("External API 삭제 성공");
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
			
		} catch (DataIntegrityViolationException e) {
		    // 사전 검사 이후 발생한 DB 참조 제약 조건 충돌도 안전하게 처리한다.
		    log.error("External API 삭제 중 데이터 무결성 오류가 발생했다. externalApiId={}", externalApiId, e);
		    
		    return ResponseEntity.status(HttpStatus.CONFLICT)
		            .body("연관된 데이터가 존재하여 External API를 삭제할 수 없습니다.");
		    
		} catch (Exception e) {
		    // 내부 오류 상세는 서버 로그에만 기록한다.
		    log.error("External API 삭제 중 오류가 발생했다. externalApiId={}", externalApiId, e);
		    
		    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
		            .body("External API 삭제 중 오류가 발생했습니다.");
		}
	}
	
	/**
	 * External API 페이징 설정 삭제 요청을 처리한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return 페이징 설정 삭제 처리 결과를 담은 HTTP 응답
	 */
	@DeleteMapping("/paging")
	public ResponseEntity<?> deleteExternalApiPaging(@RequestParam(name = "externalApiId") Long externalApiId) {
		
		try {
			
			// 1. External API 페이징 설정을 삭제한다.
			externalApiService.deleteExternalApiPaging(externalApiId);
			
			// 2. 삭제 성공 결과를 반환한다.
			return ResponseEntity.ok("External API 페이징 설정 삭제 성공");
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body("External API 페이징 설정 삭제 실패: " + e.getMessage());
		}
		
	}
	
	/**
	 * External API 즉시 실행 요청을 처리한다. 수집이 끝나기를 기다리지 않는다.
	 *
	 * @param externalApiId External API 식별자
	 * @return 시작한 실행 식별자 또는 오류 메시지를 담은 HTTP 응답
	 */
	@PostMapping("/execute")
	public ResponseEntity<?> executeExternalApi(@RequestParam(name = "externalApiId") Long externalApiId) {
		
		try {
			
			// 1. 등록된 External API의 즉시 실행을 시작한다.
			String executionId = externalApiExecutionService.start(externalApiId);
			
			// 2. 시작한 실행 식별자를 반환한다.
			return ResponseEntity.accepted().body(Map.of("executionId", executionId));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("External API 호출 실패: " + e.getMessage());
		}
	}
	
	/**
	 * External API 실행 이력 조회 요청을 처리한다.
	 *
	 * @param searchDto External API 실행 이력 검색 조건
	 * @return 페이지 정보를 포함한 실행 이력 또는 오류 메시지를 담은 HTTP 응답
	 */
	@GetMapping("/call-history")
	public ResponseEntity<?> getExternalApiCallHistory(ExternalApiCallHistorySearchDto searchDto) {
		
		try {
			
			// 1. 검색조건과 페이징 정보로 External API 실행 이력을 조회한다.
			return ResponseEntity.ok(externalApiExecutionLogService.getExecutionHistory(searchDto));
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body("External API 실행 이력 조회 실패: " + e.getMessage());
		}
	}
	
	/**
	 * External API 실행별 호출 시도 이력 조회 요청을 처리한다.
	 *
	 * @param searchDto 실행 식별자, 실패만 조회 여부와 페이징 정보
	 * @return 페이지 정보를 포함한 호출 시도 이력 또는 오류 메시지를 담은 HTTP 응답
	 */
	@GetMapping("/call-history/detail")
	public ResponseEntity<?> getExternalApiCallHistoryDetail(ExternalApiCallAttemptSearchDto searchDto) {
		
		try {
			
			// 1. 실행 식별자와 페이징 정보로 External API 호출 시도 이력을 조회한다.
			return ResponseEntity.ok(externalApiCallLogService.getCallHistoryDetail(searchDto));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("External API 호출 상세 이력 조회 실패: " + e.getMessage());
		}
	}
	
	/**
	 * External API 실행 진행 상태 조회 요청을 처리한다.
	 *
	 * @param executionIds External API 실행 식별자 목록
	 * @return 실행별 진행 상태 또는 오류 메시지를 담은 HTTP 응답
	 */
	@GetMapping("/call-history/status")
	public ResponseEntity<?> getExternalApiExecutionStatuses(@RequestParam(name = "executionIds") List<String> executionIds) {
		
		try {
			
			// 1. 실행 식별자로 진행 상태를 조회한다.
			return ResponseEntity.ok(externalApiExecutionLogService.getExecutionStatuses(executionIds));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body("External API 실행 진행 상태 조회 실패: " + e.getMessage());
		}
	}
	
	/**
	 * External API 호출 시도 상세 정보 조회 요청을 처리한다.
	 *
	 * @param apiCallLogId HTTP 호출 시도 식별자
	 * @return HTTP 호출 시도 상세 정보 또는 오류 메시지를 담은 HTTP 응답
	 */
	@GetMapping("/call-history/attempt-detail")
	public ResponseEntity<?> getExternalApiCallAttemptDetail(@RequestParam(name = "apiCallLogId") Long apiCallLogId) {
		
		try {
			
			// 1. 호출 시도 식별자로 실제 요청 정보와 HTTP 호출 결과를 조회한다.
			return ResponseEntity.ok(externalApiCallLogService.getCallAttemptDetail(apiCallLogId));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body("External API 호출 시도 상세 정보 조회 실패: " + e.getMessage());
		}
	}
	
	/**
	 * 실패한 External API 실행을 최초 설정으로 다시 실행한다.
	 *
	 * @param executionId 재처리 대상 실행 식별자
	 * @return 시작한 실행 식별자 또는 오류 메시지를 담은 HTTP 응답
	 */
	@PostMapping("/restart")
	public ResponseEntity<?> restartExternalApi(@RequestParam(name = "executionId") String executionId) {
		
		try {
			
			// 1. 실패한 External API 실행을 처음부터 재처리한다.
			String newExecutionId = externalApiExecutionService.restart(executionId);
			
			// 2. 시작한 실행 식별자를 반환한다.
			return ResponseEntity.accepted().body(Map.of("executionId", newExecutionId));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
			
		} catch (Exception e) {
			log.error("External API 재처리 중 오류가 발생했다. executionId={}", executionId, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body("External API 재처리 중 오류가 발생했습니다.");
		}
	}
	
	/**
	 * 실패한 External API 실행을 멈춘 조합과 페이지부터 이어서 실행한다.
	 *
	 * @param executionId 재처리 대상 실행 식별자
	 * @return 시작한 실행 식별자 또는 오류 메시지를 담은 HTTP 응답
	 */
	@PostMapping("/resume")
	public ResponseEntity<?> resumeExternalApi(@RequestParam(name = "executionId") String executionId) {
		
		try {
			
			// 1. 실패한 External API 실행을 멈춘 지점부터 이어서 실행한다.
			String newExecutionId = externalApiExecutionService.resume(executionId);
			
			// 2. 시작한 실행 식별자를 반환한다.
			return ResponseEntity.accepted().body(Map.of("executionId", newExecutionId));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
			
		} catch (Exception e) {
			log.error("External API 이어서 실행 중 오류가 발생했다. executionId={}", executionId, e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body("External API 이어서 실행 중 오류가 발생했습니다.");
		}
	}
	
	/**
	 * 실패한 External API 실행을 이어서 실행할 시작 지점을 조회한다.
	 *
	 * @param executionId 재처리 대상 실행 식별자
	 * @return 시작 조합, 남은 조합 수 또는 오류 메시지를 담은 HTTP 응답
	 */
	@GetMapping("/call-history/resume-point")
	public ResponseEntity<?> getExternalApiResumePoint(@RequestParam(name = "executionId") String executionId) {
		
		try {
			
			// 1. 실패한 실행의 이어서 실행 시작 지점을 조회한다.
			return ResponseEntity.ok(externalApiExecutionService.getResumePoint(executionId));
			
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
			
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
			
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("External API 이어서 실행 위치 조회 실패: " + e.getMessage());
		}
	}
	
}

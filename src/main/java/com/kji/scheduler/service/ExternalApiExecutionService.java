package com.kji.scheduler.service;

import java.io.StringReader;
import java.net.URI;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kji.scheduler.config.ExternalApiExecutorConfig;
import com.kji.scheduler.dto.CollectRawDataDto;
import com.kji.scheduler.dto.ExternalApiCallLogDto;
import com.kji.scheduler.dto.ExternalApiDto;
import com.kji.scheduler.dto.ExternalApiExecutionLogDto;
import com.kji.scheduler.dto.ExternalApiExecutionSnapshotDto;
import com.kji.scheduler.dto.ExternalApiLastRequestDto;
import com.kji.scheduler.dto.ExternalApiPagingDto;
import com.kji.scheduler.dto.ExternalApiParamDto;
import com.kji.scheduler.dto.ExternalApiParameterCombinationDto;
import com.kji.scheduler.dto.ExternalApiRestartConfigDto;
import com.kji.scheduler.dto.ExternalApiResumePointDto;


@Service
public class ExternalApiExecutionService {
	
	private static final Logger log = LoggerFactory.getLogger(ExternalApiExecutionService.class);
	
	private final RestTemplate restTemplate;
	
	private final ExternalApiParameterCombinationService parameterCombinationService;
	private final ExternalApiService externalApiService;
	private final ExternalApiCallLogService externalApiCallLogService;
	private final ExternalApiExecutionLogService externalApiExecutionLogService;
	private final ExternalApiRequestLogService externalApiRequestLogService;
	private final CollectRawDataService collectRawDataService;
	private final ExternalApiExecutionSnapshotService externalApiExecutionSnapshotService;
	private final ExternalApiErrorService externalApiErrorService;
	
	private final ObjectMapper objectMapper;
	
	// 화면에서 요청한 실행을 처리하는 전용 스레드풀
	private final Executor manualExecutor;
	
	// 실행 1회 최대 요청 수. 모든 조합의 페이지 요청을 합산한다.
	private final int maxTotalRequestCount;
	
	public ExternalApiExecutionService(ExternalApiService externalApiService,
			ExternalApiParameterCombinationService parameterCombinationService,
			RestTemplate restTemplate,
			ExternalApiCallLogService externalApiCallLogService,
			ExternalApiExecutionLogService externalApiExecutionLogService,
			ExternalApiRequestLogService externalApiRequestLogService,
			CollectRawDataService collectRawDataService,
			ExternalApiExecutionSnapshotService externalApiExecutionSnapshotService,
			ExternalApiErrorService externalApiErrorService,
			ObjectMapper objectMapper,
			@Qualifier(ExternalApiExecutorConfig.MANUAL_EXECUTOR) Executor manualExecutor,
			@Value("${external-api.max-total-request-count}") int maxTotalRequestCount) {
		this.externalApiService = externalApiService;
		this.parameterCombinationService = parameterCombinationService;
		this.restTemplate = restTemplate;
		this.externalApiCallLogService = externalApiCallLogService;
		this.externalApiExecutionLogService = externalApiExecutionLogService;
		this.externalApiRequestLogService = externalApiRequestLogService;
		this.collectRawDataService = collectRawDataService;
		this.externalApiExecutionSnapshotService = externalApiExecutionSnapshotService;
		this.externalApiErrorService = externalApiErrorService;
		this.objectMapper = objectMapper;
		this.manualExecutor = manualExecutor;
		this.maxTotalRequestCount = maxTotalRequestCount;
	}
	
	/**
	 * External API를 실행하고 실행 이력과 호출 이력을 저장한다. 수집이 끝날 때까지 호출한 스레드에서 처리한다.
	 *
	 * @param externalApiId External API 식별자
	 * @param fireInstanceId Quartz 실행 인스턴스 식별자
	 */
	public void execute(Long externalApiId, String fireInstanceId) {
		runExecution(prepareNewExecution(externalApiId, fireInstanceId));
	}
	
	/**
	 * External API 즉시 실행을 시작한다. 수집은 백그라운드에서 처리한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return 시작한 실행 ID
	 */
	public String start(Long externalApiId) {
		return submitExecution(prepareNewExecution(externalApiId, null));
	}
	
	/**
	 * 현재 등록된 설정으로 신규 실행을 준비한다.
	 *
	 * @param externalApiId External API 식별자
	 * @param fireInstanceId Quartz 실행 인스턴스 식별자, 즉시 실행 시 null
	 * @return 수집을 시작할 수 있는 실행 정보
	 */
	private PreparedExecution prepareNewExecution(Long externalApiId, String fireInstanceId) {
		
		// 1. 신규 실행 기준 시각을 생성한다.
		LocalDateTime executionTime = LocalDateTime.now();
		
		// 2. 현재 등록된 API와 파라미터 설정을 조회한다.
		ExternalApiDto externalApi = externalApiService.getExternalApi(externalApiId);
		List<ExternalApiParamDto> params = externalApiService.getExternalApiParamList(externalApiId);
		ExternalApiPagingDto paging = externalApiService.getExternalApiPaging(externalApiId);
		
		// 3. 일반 실행으로 준비한다.
		return prepareExecution(
				externalApi,
				params,
				paging,
				executionTime,
				fireInstanceId,
				null,
				null,
				1,
				null
		);
	}
	
	/**
	 * 실패한 External API 실행을 최초 스냅샷 기준으로 처음부터 재실행한다. 수집은 백그라운드에서 처리한다.
	 *
	 * @param sourceExecutionId 재처리 대상 실행 ID
	 * @return 시작한 실행 ID
	 */
	public String restart(String sourceExecutionId) {
		
		// 1. 재처리 대상 실행부터 최초 실행까지의 실행 이력을 조회한다.
		List<ExternalApiExecutionLogDto> reprocessChain = getReprocessChain(sourceExecutionId);
		
		// 2. 같은 실행을 두 번 재처리하지 않도록 확인한다.
		validateNotReprocessed(sourceExecutionId);
		
		// 3. 최초 실행의 설정 스냅샷을 복원한다.
		ExternalApiRestartConfigDto config = restoreOriginalConfig(reprocessChain);
		
		// 4. 최초 실행의 설정으로 전체 수집을 첫 조합부터 다시 실행한다.
		return submitExecution(prepareExecution(
				config.getExternalApi(),
				config.getParams(),
				config.getPaging(),
				config.getExecutionBaseTime(),
				null,
				"RESTART",
				sourceExecutionId,
				1,
				null
		));
	}
	
	/**
	 * 실패한 External API 실행을 멈춘 조합과 페이지부터 이어서 실행한다. 수집은 백그라운드에서 처리한다.
	 *
	 * @param sourceExecutionId 재처리 대상 실행 ID
	 * @return 시작한 실행 ID
	 */
	public String resume(String sourceExecutionId) {
		
		// 1. 재처리 대상 실행부터 최초 실행까지의 실행 이력을 조회한다.
		List<ExternalApiExecutionLogDto> reprocessChain = getReprocessChain(sourceExecutionId);
		
		// 2. 같은 실행을 두 번 재처리하지 않도록 확인한다.
		validateNotReprocessed(sourceExecutionId);
		
		// 3. 최초 실행의 설정 스냅샷을 복원한다.
		ExternalApiRestartConfigDto config = restoreOriginalConfig(reprocessChain);
		
		// 4. 이어서 실행할 시작 조합과 페이지를 계산한다.
		ExternalApiResumePointDto resumePoint = createResumePoint(reprocessChain, config);
		
		if (resumePoint.getRemainingCombinationCount() < 1) {
			throw new IllegalStateException("이어서 실행할 파라미터 조합이 없습니다.");
		}
		
		// 5. 최초 실행의 설정으로 멈춘 지점부터 수집을 실행한다.
		return submitExecution(prepareExecution(
				config.getExternalApi(),
				config.getParams(),
				config.getPaging(),
				config.getExecutionBaseTime(),
				null,
				"RESUME",
				sourceExecutionId,
				resumePoint.getCombinationNo(),
				resumePoint.getPageNo()
		));
	}
	
	/**
	 * 실패한 External API 실행을 이어서 실행할 시작 지점을 조회한다.
	 *
	 * @param executionId 재처리 대상 실행 ID
	 * @return 이어서 실행할 시작 지점과 남은 조합 수
	 */
	public ExternalApiResumePointDto getResumePoint(String executionId) {
		
		// 1. 재처리 대상 실행부터 최초 실행까지의 실행 이력을 조회한다.
		List<ExternalApiExecutionLogDto> reprocessChain = getReprocessChain(executionId);
		
		// 2. 최초 실행의 설정 스냅샷을 복원한다.
		ExternalApiRestartConfigDto config = restoreOriginalConfig(reprocessChain);
		
		// 3. 시작 지점과 재처리 여부를 반환한다.
		ExternalApiResumePointDto resumePoint = createResumePoint(reprocessChain, config);
		resumePoint.setReprocessedYn(externalApiExecutionLogService.isReprocessed(executionId) ? "Y" : "N");
		
		return resumePoint;
	}
	
	/**
	 * 재처리 대상 실행부터 원본 실행 관계를 따라 최초 실행까지 조회한다.
	 *
	 * @param sourceExecutionId 재처리 대상 실행 ID
	 * @return 재처리 대상 실행이 첫 번째, 최초 실행이 마지막인 실행 이력 목록
	 */
	private List<ExternalApiExecutionLogDto> getReprocessChain(String sourceExecutionId) {
		
		// 1. 재처리 대상 실행이 실패 상태인지 확인한다.
		ExternalApiExecutionLogDto current = externalApiExecutionLogService.getRestartTarget(sourceExecutionId);
		
		List<ExternalApiExecutionLogDto> reprocessChain = new ArrayList<>();
		Set<String> visited = new HashSet<>();
		
		// 2. 원본 스냅샷을 보유한 최초 실행까지 추적한다.
		while (true) {
			
			if (!visited.add(current.getExecutionId())) {
				throw new IllegalStateException("External API 재처리 실행 이력에 순환 참조가 있습니다.");
			}
			
			reprocessChain.add(current);
			
			if (current.getSourceExecutionId() == null) {
				break;
			}
			
			current = externalApiExecutionLogService.getRestartTarget(current.getSourceExecutionId());
		}
		
		return reprocessChain;
	}
	
	/**
	 * 이미 재처리한 실행을 다시 재처리하지 않도록 확인한다.
	 * 같은 실패 실행을 두 번 재처리하면 같은 데이터가 중복 수집된다.
	 *
	 * @param sourceExecutionId 재처리 대상 실행 ID
	 */
	private void validateNotReprocessed(String sourceExecutionId) {
		
		if (externalApiExecutionLogService.isReprocessed(sourceExecutionId)) {
			throw new IllegalStateException(ExternalApiExecutionLogService.ALREADY_REPROCESSED_MESSAGE);
		}
	}
	
	/**
	 * 최초 실행의 설정 스냅샷에 현재 인증정보를 적용하여 실행 설정을 복원한다.
	 *
	 * @param reprocessChain 재처리 대상 실행부터 최초 실행까지의 실행 이력
	 * @return 복원한 실행 설정
	 */
	private ExternalApiRestartConfigDto restoreOriginalConfig(List<ExternalApiExecutionLogDto> reprocessChain) {
		
		ExternalApiExecutionLogDto source = reprocessChain.get(0);
		ExternalApiExecutionLogDto original = reprocessChain.get(reprocessChain.size() - 1);
		
		// 1. 최초 실행의 설정 스냅샷을 조회한다.
		ExternalApiExecutionSnapshotDto snapshot = externalApiExecutionSnapshotService.getSnapshot(original.getExecutionId());
		
		// 2. 현재 유효한 인증정보와 인증 파라미터를 조회한다.
		ExternalApiDto currentApi = externalApiService.getExternalApi(source.getExternalApiId());
		
		List<ExternalApiParamDto> currentParams = externalApiService.getExternalApiParamList(source.getExternalApiId());
		
		// 3. 원본 스냅샷을 복원한다.
		return externalApiExecutionSnapshotService.restoreRestartConfig(
				snapshot,
				currentApi,
				currentParams
		);
	}
	
	/**
	 * 마지막 요청 이력을 기준으로 이어서 실행할 시작 조합과 페이지를 계산한다.
	 *
	 * 실행은 요청이 최종 실패하면 바로 중단되므로, 마지막 요청이 곧 멈춘 지점이다.
	 * - 마지막 요청이 실패했으면 그 조합과 페이지부터 다시 요청한다.
	 * - 마지막 요청이 성공했으면 그 다음 페이지(페이징 미사용 시 다음 조합)부터 요청한다.
	 *
	 * @param reprocessChain 재처리 대상 실행부터 최초 실행까지의 실행 이력
	 * @param config 최초 실행 설정
	 * @return 이어서 실행할 시작 지점
	 */
	private ExternalApiResumePointDto createResumePoint(
			List<ExternalApiExecutionLogDto> reprocessChain,
			ExternalApiRestartConfigDto config) {
		
		// 1. 최초 실행 기준 전체 조합 수를 계산한다.
		int totalCombinationCount = parameterCombinationService
				.createCombinations(config.getParams(), config.getExecutionBaseTime())
				.size();
		
		// 2. 마지막 요청 이력을 조회한다. 첫 요청 전에 실패한 재처리 실행은 이전 실행의 위치를 이어받는다.
		ExternalApiLastRequestDto lastRequest = null;
		
		for (ExternalApiExecutionLogDto executionLog : reprocessChain) {
			
			lastRequest = externalApiRequestLogService.findLastRequest(executionLog.getExecutionId());
			
			if (lastRequest != null) {
				break;
			}
		}
		
		// 3. 마지막 요청 위치로 시작 조합과 페이지를 결정한다.
		boolean pagingEnabled = config.getPaging() != null && "Y".equals(config.getPaging().getEnabled());
		
		int combinationNo;
		Integer pageNo;
		
		if (lastRequest == null) {
			
			// 3-1. 요청 이력이 없으면 첫 조합부터 실행한다.
			combinationNo = 1;
			pageNo = null;
			
		} else if (lastRequest.getCombinationNo() == null) {
			
			// 3-2. 조합 순번을 저장하기 전의 과거 실행은 위치를 알 수 없다.
			throw new IllegalStateException("조합 순번이 없는 과거 실행은 이어서 실행할 수 없습니다.");
			
		} else if (!"Y".equals(lastRequest.getSuccessYn())) {
			
			// 3-3. 마지막 요청이 실패했으면 그 요청부터 다시 실행한다.
			combinationNo = lastRequest.getCombinationNo();
			pageNo = pagingEnabled ? lastRequest.getPageNo() : null;
			
		} else if (pagingEnabled) {
			
			// 3-4. 페이징 요청이 성공한 뒤 중단됐으면 같은 조합의 다음 페이지부터 실행한다.
			combinationNo = lastRequest.getCombinationNo();
			pageNo = lastRequest.getPageNo() + 1;
			
		} else {
			
			// 3-5. 페이징 없는 요청이 성공한 뒤 중단됐으면 다음 조합부터 실행한다.
			combinationNo = lastRequest.getCombinationNo() + 1;
			pageNo = null;
		}
		
		// 4. 시작 지점과 남은 조합 수를 반환한다.
		ExternalApiResumePointDto resumePoint = new ExternalApiResumePointDto();
		resumePoint.setCombinationNo(combinationNo);
		resumePoint.setPageNo(pageNo);
		resumePoint.setTotalCombinationCount(totalCombinationCount);
		resumePoint.setRemainingCombinationCount(Math.max(totalCombinationCount - combinationNo + 1, 0));
		
		return resumePoint;
	}
	
	/**
	 * 실행 이력을 시작하고 수집에 필요한 설정을 검증한다. 검증에 실패하면 실행 이력을 실패로 종료한다.
	 *
	 * @param externalApi 실행할 API 설정
	 * @param params 실행할 파라미터 설정
	 * @param paging 페이징 설정
	 * @param executionTime 파라미터 계산 기준 시각
	 * @param fireInstanceId Quartz 실행 인스턴스 식별자
	 * @param reprocessMode 재처리 방식, 일반 실행 시 null
	 * @param sourceExecutionId 원본 실행 식별자, 일반 실행 시 null
	 * @param startCombinationNo 실행을 시작할 조합 순번. 일반 실행과 RESTART는 1
	 * @param startPageNo 시작 조합의 시작 페이지 번호. null이면 페이징 설정의 시작 페이지
	 * @return 수집을 시작할 수 있는 실행 정보
	 */
	private PreparedExecution prepareExecution(
			ExternalApiDto externalApi,
			List<ExternalApiParamDto> params,
			ExternalApiPagingDto paging,
			LocalDateTime executionTime,
			String fireInstanceId,
			String reprocessMode,
			String sourceExecutionId,
			int startCombinationNo,
			Integer startPageNo) {
		
		// 1. 실행 식별자를 생성한다.
		String executionId = UUID.randomUUID().toString();
		
		// 2. API URL을 검증한다.
		externalApiService.validateExternalApiUrl(externalApi.getApiUrl());
		
		// 3. 실행 이력을 생성한다.
		ExternalApiExecutionLogDto executionLog = new ExternalApiExecutionLogDto();
		executionLog.setExecutionId(executionId);
		executionLog.setExternalApiId(externalApi.getExternalApiId());
		executionLog.setFireInstanceId(fireInstanceId);
		executionLog.setReprocessMode(reprocessMode);
		executionLog.setSourceExecutionId(sourceExecutionId);
		
		externalApiExecutionLogService.insertStart(executionLog);
		
		try {
			
			// 4. API 사용 여부와 인증정보를 확인한다.
			if (!"Y".equals(externalApi.getEnabled())) {
				throw new ExternalApiProcessException("사용 중지된 External API입니다.");
			}
			
			validateAuthentication(externalApi);
			
			// 5. 기존 파라미터 조합 생성 로직을 사용한다.
			List<ExternalApiParameterCombinationDto> combinations =
					parameterCombinationService.createCombinations(params, executionTime);
			
			// 6. 기존 페이징 설정 검증 로직을 수행한다.
			boolean pagingEnabled = paging != null && "Y".equals(paging.getEnabled());
			
			if (pagingEnabled) {
				if (!"PAGE".equals(paging.getPaginationType())) {
					throw new ExternalApiProcessException("지원하지 않는 페이징 방식입니다.");
				}
				
				if (!"TOTAL_COUNT".equals(paging.getTerminationType())) {
					throw new ExternalApiProcessException("지원하지 않는 페이징 종료 방식입니다.");
				}
			}
			
			// 7. 일반 실행에서만 스냅샷을 생성한다.
			if (reprocessMode == null) {
				externalApiExecutionSnapshotService.saveSnapshot(
						executionId,
						executionTime,
						externalApi,
						params,
						paging
				);
			}
			
			return new PreparedExecution(
					externalApi,
					pagingEnabled ? paging : null,
					executionLog,
					combinations,
					startCombinationNo,
					startPageNo
			);
			
		} catch (Exception e) {
			
			// 8. 오류 원인을 분류하여 실행 이력에 저장한다.
			externalApiExecutionLogService.markFailed(executionLog, externalApiErrorService.buildErrorMessage(e));
			throw e;
		}
	}
	
	/**
	 * 준비한 실행을 전용 스레드풀에 맡기고 바로 반환한다.
	 *
	 * @param execution 준비한 실행 정보
	 * @return 시작한 실행 ID
	 */
	private String submitExecution(PreparedExecution execution) {
		
		String executionId = execution.executionLog().getExecutionId();
		
		try {
			
			// 1. 수집을 백그라운드 스레드에 맡긴다. 결과는 실행 이력에 남는다.
			manualExecutor.execute(() -> {
				try {
					runExecution(execution);
				} catch (Exception e) {
					log.error("External API 백그라운드 실행 실패. executionId: {}", executionId, e);
				}
			});
			
		} catch (RejectedExecutionException e) {
			
			// 2. 사용할 수 있는 스레드가 없으면 실행을 실패로 종료하고 안내한다.
			String errorMessage = "동시에 실행할 수 있는 API 수를 초과했습니다. 다른 실행이 끝난 뒤 다시 시도하세요.";
			
			externalApiExecutionLogService.markFailed(execution.executionLog(), errorMessage);
			throw new ExternalApiProcessException(errorMessage, e);
		}
		
		return executionId;
	}
	
	/**
	 * 준비한 실행의 모든 요청을 호출하고 결과를 실행 이력에 저장한다.
	 *
	 * @param execution 준비한 실행 정보
	 */
	private void runExecution(PreparedExecution execution) {
		
		ExternalApiDto externalApi = execution.externalApi();
		ExternalApiPagingDto paging = execution.paging();
		ExternalApiExecutionLogDto executionLog = execution.executionLog();
		List<ExternalApiParameterCombinationDto> combinations = execution.combinations();
		
		String executionId = executionLog.getExecutionId();
		String fireInstanceId = executionLog.getFireInstanceId();
		String sourceExecutionId = executionLog.getSourceExecutionId();
		int startCombinationNo = execution.startCombinationNo();
		
		try {
			
			// 1. 전체 실행에서 사용할 요청 순번을 초기화한다.
			int requestSequence = 1;
			
			// 2. 생성된 파라미터 조합을 시작 조합부터 순서대로 실행한다.
			for (int combinationNo = startCombinationNo - 1; combinationNo < combinations.size(); combinationNo++) {
				
				// 2-1. 현재 조합 순번과 요청 파라미터를 생성한다.
				int currentCombinationNo = combinationNo + 1;
				
				ExternalApiParameterCombinationDto combination = combinations.get(combinationNo);
				
				Map<String, String> headers = new LinkedHashMap<>(combination.getHeaders());
				Map<String, String> queryParams = new LinkedHashMap<>(combination.getQueryParams());
				Map<String, String> bodyParams = new LinkedHashMap<>(combination.getBodyParams());
				
				// 2-2. 현재 유효한 인증정보를 적용한다.
				applyAuthentication(externalApi, headers, queryParams);
				
				// 2-3. 페이징이 없으면 현재 조합을 한 번 호출한다.
				if (paging == null) {
					
					if (requestSequence > maxTotalRequestCount) {
						throw new ExternalApiProcessException("External API 전체 최대 요청 횟수를 초과했습니다.");
					}
					
					executeRequest(
							externalApi,
							null,
							executionId,
							fireInstanceId,
							requestSequence,
							currentCombinationNo,
							null,
							sourceExecutionId,
							headers,
							queryParams,
							bodyParams
					);
					
					requestSequence++;
					continue;
				}
				
				// 2-4. 페이징이 있으면 현재 조합을 페이지별로 실행한다. 이어서 실행하는 첫 조합만 멈춘 페이지부터 시작한다.
				Integer pageNo = currentCombinationNo == startCombinationNo ? execution.startPageNo() : null;
				
				requestSequence = executePagePagination(
						externalApi,
						paging,
						executionId,
						fireInstanceId,
						requestSequence,
						currentCombinationNo,
						pageNo,
						sourceExecutionId,
						headers,
						queryParams,
						bodyParams
				);
			}
			
			// 3. 모든 요청이 성공하면 실행 이력을 완료한다.
			externalApiExecutionLogService.markSuccess(executionLog);
			
		} catch (Throwable e) {
			
			// 4. 오류 원인을 분류하여 실행 이력에 저장한다. RUNNING이 남으면 같은 API를 다시 실행할 수 없으므로 Error도 기록한다.
			String errorMessage = e instanceof Exception exception
					? externalApiErrorService.buildErrorMessage(exception)
					: "외부 API 처리 오류 (" + e.getClass().getSimpleName() + ")";
			
			externalApiExecutionLogService.markFailed(executionLog, errorMessage);
			throw e;
		}
	}
	
	/**
	 * External API 요청 한 건을 실행하고 실패 시 설정된 정책에 따라 재시도한다.
	 *
	 * @param externalApi 호출할 External API 정보
	 * @param paging 페이징 설정, 페이징 미사용 시 null
	 * @param executionId External API 실행 식별자
	 * @param fireInstanceId Quartz 실행 인스턴스 식별자
	 * @param requestSequence 현재 요청 순번
	 * @param combinationNo 파라미터 조합 순번
	 * @param pageNo 실제 요청 페이지 번호, 페이징 미사용 시 null
	 * @param sourceExecutionId 직접 재처리한 이전 실행 식별자. 일반 실행 시 NULL
	 * @param headers 요청에 적용할 HTTP 헤더 정보
	 * @param queryParams 요청 URL에 적용할 쿼리 파라미터 정보
	 * @param bodyParams 요청 본문에 적용할 파라미터 정보
	 * @return External API HTTP 응답 정보
	 */
	private ResponseEntity<String> executeRequest(
			ExternalApiDto externalApi,
			ExternalApiPagingDto paging,
			String executionId,
			String fireInstanceId,
			int requestSequence,
			int combinationNo,
			Integer pageNo,
			String sourceExecutionId,
			Map<String, String> headers,
			Map<String, String> queryParams,
			Map<String, String> bodyParams) {
		
		// 1. 재처리인 경우 원본 요청 ID를 확인한다.
		Long originalRequestId = externalApiRequestLogService.findOriginalRequestId(
				sourceExecutionId,
				combinationNo,
				pageNo
		);
		
		// 2. 현재 실행의 새로운 논리적 요청을 저장한다.
		Long requestId = externalApiRequestLogService.saveRequest(
				externalApi,
				executionId,
				requestSequence,
				combinationNo,
				pageNo,
				originalRequestId,
				queryParams,
				bodyParams
		);
		
		// 2. External API 최대 호출 시도 횟수를 계산한다.
		int maxAttempts = 1;
		
		if ("Y".equals(externalApi.getRetryEnabled())) {
			maxAttempts += externalApi.getMaxRetryCount();
		}
		
		// 3. External API를 호출하고 실패 시 설정된 정책에 따라 재시도한다.
		for (int attemptNo = 1; attemptNo <= maxAttempts; attemptNo++) {
			try {
				
				return executeAttempt(
						externalApi,
						paging,
						executionId,
						fireInstanceId,
						requestId,
						requestSequence,
						pageNo,
						attemptNo,
						headers,
						queryParams,
						bodyParams
				);
				
			} catch (RestClientResponseException | ResourceAccessException e) {
				
				// 4. 재시도 가능한 오류인지 확인한다.
				boolean retryable = isRetryable(e);
				boolean hasNextAttempt = attemptNo < maxAttempts;
				
				if (!retryable || !hasNextAttempt) {
					throw e;
				}
				
				// 5. 다음 호출 전 재시도 간격만큼 대기한다.
				waitRetryInterval(externalApi, attemptNo);
			}
		}
		
		throw new ExternalApiProcessException("External API 호출 결과를 확인할 수 없습니다.");
		
	}
	
	/**
	 * External API를 한 번 호출하고 호출 이력과 응답 원본 데이터를 저장한다.
	 *
	 * @param externalApi 호출할 External API 정보
	 * @param paging 페이징 설정, 페이징 미사용 시 null
	 * @param executionId External API 실행 식별자
	 * @param fireInstanceId Quartz 실행 인스턴스 식별자
	 * @param requestId 논리적 HTTP 요청 식별자
	 * @param requestSequence 현재 요청 순번
	 * @param pageNo 실제 요청 페이지 번호, 페이징 미사용 시 null
	 * @param attemptNo 현재 호출 시도 횟수
	 * @param headers 요청에 적용할 HTTP 헤더 정보
	 * @param queryParams 요청 URL에 적용할 쿼리 파라미터 정보
	 * @param bodyParams 요청 본문에 적용할 파라미터 정보
	 * @return External API HTTP 응답 정보
	 */
	private ResponseEntity<String> executeAttempt(
			ExternalApiDto externalApi,
			ExternalApiPagingDto paging,
			String executionId,
			String fireInstanceId,
			Long requestId,
			int requestSequence,
			Integer pageNo,
			int attemptNo,
			Map<String, String> headers,
			Map<String, String> queryParams,
			Map<String, String> bodyParams) {
		
		ExternalApiCallLogDto callLog = new ExternalApiCallLogDto();
		callLog.setRequestId(requestId);
		callLog.setExternalApiId(externalApi.getExternalApiId());
		callLog.setExecutionId(executionId);
		callLog.setFireInstanceId(fireInstanceId);
		callLog.setRequestSequence(requestSequence);
		callLog.setPageNo(pageNo);
		callLog.setAttemptNo(attemptNo);
		
		// 1. External API 호출 시작 이력을 저장한다.
		externalApiCallLogService.insertStart(callLog);
		
		// 2. External API 호출 소요 시간 측정을 시작한다.
		long startTime = System.nanoTime();
		
		try {
			
			// 3. External API를 호출한다.
			ResponseEntity<String> response = callExternalApi(externalApi, headers, queryParams, bodyParams);
			callLog.setHttpStatus(response.getStatusCode().value());
			
			// 4. 리다이렉트 응답은 허용하지 않는다.
			if (response.getStatusCode().is3xxRedirection()) {
				throw new ExternalApiProcessException("외부 API 리다이렉트 응답은 허용하지 않습니다.");
			}
			
			// 5. 페이징 응답은 전체 건수가 있어야 정상 응답으로 보고 원본을 저장한다.
			//    HTTP 200으로 온 오류 응답을 성공으로 기록하면 이어서 실행이 이 페이지를 건너뛴다.
			if (paging != null) {
				validateTotalCount(response.getBody(), paging.getTotalCountPath());
			}
			
			// 6. External API 응답 원본 데이터를 구성한다.
			CollectRawDataDto rawData = new CollectRawDataDto();
			rawData.setRequestId(requestId);
			rawData.setExecutionId(executionId);
			rawData.setExternalApiId(externalApi.getExternalApiId());
			rawData.setRequestSequence(requestSequence);
			rawData.setResponseBody(response.getBody());
			
			if (response.getHeaders().getContentType() != null) {
				rawData.setContentType(response.getHeaders().getContentType().toString());
			}
			
			// 7. External API 응답 원본과 자동 가공 등록 요청을 저장하고 가공 작업 등록을 시도한다.
			collectRawDataService.insertCollectRawData(rawData);
			
			// 8. External API 호출 성공 정보를 저장한다.
			long runMillis = (System.nanoTime() - startTime) / 1_000_000;
			
			callLog.setRunMillis(runMillis);
			
			externalApiCallLogService.markSuccess(callLog);
			
			// 9. External API 호출 결과를 기록한다.
			log.info(
					"External API 호출 완료. externalApiId: {}, apiName: {}, requestSequence: {}, attemptNo: {}, statusCode: {}, runMillis: {}",
					externalApi.getExternalApiId(),
					externalApi.getApiName(),
					requestSequence,
					attemptNo,
					response.getStatusCode(),
					runMillis
			);
			
			return response;
			
		} catch (RestClientResponseException e) {
			
			// 10. HTTP 오류 응답 정보를 저장한다.
			long runMillis = (System.nanoTime() - startTime) / 1_000_000;
			String errorMessage = externalApiErrorService.buildErrorMessage(e);
			
			callLog.setHttpStatus(e.getStatusCode().value());
			callLog.setRunMillis(runMillis);
			
			externalApiCallLogService.markFailed(callLog, errorMessage);
			
			log.error(
					"External API 호출 실패. externalApiId: {}, apiName: {}, requestSequence: {}, attemptNo: {}, statusCode: {}",
					externalApi.getExternalApiId(),
					externalApi.getApiName(),
					requestSequence,
					attemptNo,
					e.getStatusCode(),
					e
			);
			
			throw e;
			
		} catch (ResourceAccessException e) {
			
			// 11. External API 통신 오류 정보를 저장한다.
			long runMillis = (System.nanoTime() - startTime) / 1_000_000;
			String errorMessage = externalApiErrorService.buildErrorMessage(e);
			
			callLog.setRunMillis(runMillis);
			
			externalApiCallLogService.markFailed(callLog, errorMessage);
			
			log.error(
					"External API 통신 실패. externalApiId: {}, apiName: {}, attemptNo: {}",
					externalApi.getExternalApiId(),
					externalApi.getApiName(),
					attemptNo,
					e
			);
			
			throw e;
			
		} catch (Exception e) {
			
			// 12. External API 호출 중 발생한 오류 정보를 저장한다.
			long runMillis = (System.nanoTime() - startTime) / 1_000_000;
			String errorMessage = externalApiErrorService.buildErrorMessage(e);
			
			callLog.setRunMillis(runMillis);
			
			externalApiCallLogService.markFailed(callLog, errorMessage);
			
			log.error(
					"External API 호출 중 오류 발생. externalApiId: {}, apiName: {}, attemptNo: {}",
					externalApi.getExternalApiId(),
					externalApi.getApiName(),
					attemptNo,
					e
			);
			
			throw e;
		}
	}
	
	/**
	 * External API의 현재 파라미터 조합에 페이징을 적용하여 실행한다.
	 *
	 * @param externalApi External API 정보
	 * @param paging 페이징 설정
	 * @param executionId External API 실행 식별자
	 * @param fireInstanceId Quartz 실행 인스턴스 식별자
	 * @param requestSequence 전체 실행의 시작 요청 순번
	 * @param combinationNo 파라미터 조합 순번
	 * @param startPageNo 시작 페이지 번호. null이면 페이징 설정의 시작 페이지
	 * @param sourceExecutionId 직접 재처리한 이전 실행 식별자. 일반 실행 시 NULL
	 * @param headers HTTP 요청 헤더
	 * @param queryParams 쿼리 파라미터
	 * @param bodyParams 본문 파라미터
	 * @return 다음 요청에 사용할 요청 순번
	 */
	private int executePagePagination(
			ExternalApiDto externalApi,
			ExternalApiPagingDto paging,
			String executionId,
			String fireInstanceId,
			int requestSequence,
			int combinationNo,
			Integer startPageNo,
			String sourceExecutionId,
			Map<String, String> headers,
			Map<String, String> queryParams,
			Map<String, String> bodyParams) {
		
		// 1. 현재 조합의 시작 페이지를 설정한다.
		int currentPage = startPageNo != null ? startPageNo : paging.getPageStart();
		
		// 2. 이어서 실행할 때도 이전 실행에서 요청한 페이지까지 세어 종료 판단과 최대 요청 횟수를 맞춘다.
		int firstPageRequestCount = currentPage - paging.getPageStart() + 1;
		
		// 3. 현재 조합에서 사용할 최대 요청 횟수까지 반복한다.
		for (int pageRequestCount = firstPageRequestCount; pageRequestCount <= paging.getMaxRequestCount(); pageRequestCount++) {
			
			// 4. 전체 실행의 최대 요청 횟수를 확인한다.
			if (requestSequence > maxTotalRequestCount) {
				throw new ExternalApiProcessException("External API 전체 최대 요청 횟수를 초과했습니다.");
			}
			
			// 5. 현재 페이지 호출용 파라미터를 복사한다.
			Map<String, String> pageQueryParams = new LinkedHashMap<>(queryParams);
			Map<String, String> pageBodyParams = new LinkedHashMap<>(bodyParams);
			
			// 6. 현재 페이지 번호와 페이지 크기를 설정한다.
			applyPagingParams(paging, currentPage, pageQueryParams, pageBodyParams);
			
			// 7. 현재 페이지의 External API를 호출한다.
			ResponseEntity<String> response = executeRequest(
					externalApi,
					paging,
					executionId,
					fireInstanceId,
					requestSequence,
					combinationNo,
					currentPage,
					sourceExecutionId,
					headers,
					pageQueryParams,
					pageBodyParams
			);
			
			// 8. 응답에서 전체 데이터 건수를 조회한다.
			long totalCount = extractTotalCount(response.getBody(), paging.getTotalCountPath());
			
			// 9. 페이지 호출 정보를 기록한다.
			log.info(
					"External API 페이징 호출 완료. externalApiId: {}, requestSequence: {}, currentPage: {}, pageSize: {}, totalCount: {}",
					externalApi.getExternalApiId(),
					requestSequence,
					currentPage,
					paging.getPageSize(),
					totalCount
			);
			
			// 10. 전체 요청 순번을 증가시킨다.
			requestSequence++;
			
			// 11. 현재 조합의 마지막 페이지이면 다음 요청 순번을 반환한다.
			if ((long) pageRequestCount * paging.getPageSize() >= totalCount) {
				return requestSequence;
			}
			
			// 12. 다음 페이지 번호를 설정한다.
			currentPage++;
		}
		
		// 13. 최대 요청 횟수 안에 페이징이 종료되지 않으면 예외를 발생시킨다.
		throw new ExternalApiProcessException(
				"External API 페이징 최대 요청 횟수를 초과했습니다. "
						+ "externalApiId: " + externalApi.getExternalApiId()
						+ ", maxRequestCount: " + paging.getMaxRequestCount()
		);
	}
	
	/**
	 * 현재 페이지 번호와 페이지 크기를 요청 파라미터에 적용한다.
	 *
	 * @param paging External API 페이징 설정
	 * @param currentPage 현재 페이지 번호
	 * @param queryParams 요청 URL에 적용할 쿼리 파라미터 정보
	 * @param bodyParams 요청 본문에 적용할 파라미터 정보
	 */
	private void applyPagingParams(
			ExternalApiPagingDto paging,
			int currentPage,
			Map<String, String> queryParams,
			Map<String, String> bodyParams) {
		
		// 1. 페이지 번호 파라미터를 적용한다.
		switch (paging.getPageParamLocation()) {
			case "QUERY" ->
				queryParams.put(paging.getPageParamName(), String.valueOf(currentPage));
				
			case "BODY" ->
				bodyParams.put(paging.getPageParamName(), String.valueOf(currentPage));
				
			default ->
				throw new ExternalApiProcessException("지원하지 않는 페이지 번호 파라미터 위치입니다. location: " + paging.getPageParamLocation());
		}
		
		// 2. 페이지 크기 파라미터를 적용한다.
		switch (paging.getSizeParamLocation()) {
			case "QUERY" ->
				queryParams.put(paging.getSizeParamName(), String.valueOf(paging.getPageSize()));
				
			case "BODY" ->
				bodyParams.put(paging.getSizeParamName(), String.valueOf(paging.getPageSize()));
				
			default ->
				throw new ExternalApiProcessException("지원하지 않는 페이지 크기 파라미터 위치입니다. location: " + paging.getSizeParamLocation());
		}
		
	}
	
	/**
	 * 응답에서 전체 데이터 건수를 읽을 수 있는지 확인한다.
	 *
	 * @param responseBody External API 응답 본문
	 * @param totalCountPath 점(.)으로 구분된 전체 건수 조회 경로
	 * @throws ExternalApiProcessException 전체 건수를 읽을 수 없는 경우. 응답에 오류 코드가 있으면 메시지로 사용한다.
	 */
	private void validateTotalCount(String responseBody, String totalCountPath) {
		
		try {
			extractTotalCount(responseBody, totalCountPath);
			
		} catch (ExternalApiProcessException e) {
			
			String responseErrorMessage = externalApiErrorService.findResponseErrorMessage(responseBody);
			
			if (responseErrorMessage != null) {
				throw new ExternalApiProcessException(responseErrorMessage, e);
			}
			
			throw e;
		}
	}
	
	/**
	 * JSON 또는 XML 응답에서 전체 데이터 건수를 조회한다.
	 *
	 * @param responseBody External API 응답 본문
	 * @param totalCountPath 점(.)으로 구분된 전체 건수 조회 경로
	 * @return 전체 데이터 건수
	 */
	private long extractTotalCount(String responseBody, String totalCountPath) {
		
		// 1. 응답 데이터와 전체 건수 경로를 확인한다.
		if (responseBody == null || responseBody.isBlank()) {
			throw new ExternalApiProcessException("External API 응답 데이터가 없어 전체 건수를 확인할 수 없습니다.");
		}
		
		if (totalCountPath == null || totalCountPath.isBlank()) {
			throw new ExternalApiProcessException("전체 건수 조회 경로가 설정되지 않았습니다.");
		}
		
		String trimmedBody = responseBody.trim();
		
		// 2. JSON 응답이면 JSON 경로에서 전체 건수를 조회한다.
		if (trimmedBody.startsWith("{") || trimmedBody.startsWith("[")) {
			return extractJsonTotalCount(trimmedBody, totalCountPath);
		}
		
		// 3. XML 응답이면 XML 경로에서 전체 건수를 조회한다.
		if (trimmedBody.startsWith("<")) {
			return extractXmlTotalCount(trimmedBody, totalCountPath);
		}
		
		throw new ExternalApiProcessException("지원하지 않는 External API 응답 형식입니다.");
		
	}
	
	/**
	 * JSON 응답의 지정된 경로에서 전체 데이터 건수를 조회한다.
	 *
	 * @param responseBody External API 응답 본문
	 * @param totalCountPath 점(.)으로 구분된 전체 건수 조회 경로
	 * @return 전체 데이터 건수
	 */
	private long extractJsonTotalCount(String responseBody, String totalCountPath) {
		
		try {
			
			// 1. JSON 응답을 파싱한다.
			JsonNode currentNode = objectMapper.readTree(responseBody);
			
			// 2. 설정된 경로를 순서대로 이동한다.
			for (String path : totalCountPath.split("\\.")) {
				currentNode = currentNode.path(path);
				
				if (currentNode.isMissingNode() || currentNode.isNull()) {
					throw new ExternalApiProcessException("JSON 응답에서 전체 건수 경로를 찾을 수 없습니다. totalCountPath: " + totalCountPath);
				}
			}
			
			// 3. 전체 건수를 숫자로 변환한다.
			return currentNode.asLong();
			
		} catch (IllegalStateException e) {
			throw e;
			
		} catch (Exception e) {
			throw new ExternalApiProcessException("JSON 응답의 전체 건수 조회에 실패했습니다. totalCountPath: " + totalCountPath, e);
		}
		
	}
	
	/**
	 * XML 응답의 지정된 경로에서 전체 데이터 건수를 조회한다.
	 *
	 * @param responseBody External API 응답 본문
	 * @param totalCountPath 점(.)으로 구분된 전체 건수 조회 경로
	 * @return 전체 데이터 건수
	 */
	private long extractXmlTotalCount(String responseBody, String totalCountPath) {
		
		try {
			
			// 1. XML Document를 생성한다.
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
			factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
			
			Document document = factory.newDocumentBuilder().parse(
					new InputSource(new StringReader(responseBody))
			);
			
			// 2. 점(.) 형식의 경로를 XPath 형식으로 변환한다.
			String xpathExpression = "/" + totalCountPath.replace(".", "/");
			
			// 3. XML 응답에서 전체 건수를 조회한다.
			String totalCountValue = (String) XPathFactory.newInstance()
					.newXPath()
					.evaluate(xpathExpression, document, XPathConstants.STRING);
			
			if (totalCountValue == null || totalCountValue.isBlank()) {
				throw new ExternalApiProcessException("XML 응답에서 전체 건수 경로를 찾을 수 없습니다. totalCountPath: " + totalCountPath);
			}
			
			// 4. 전체 건수를 숫자로 변환한다.
			return Long.parseLong(totalCountValue.trim());
			
		} catch (IllegalStateException e) {
			throw e;
			
		} catch (Exception e) {
			throw new ExternalApiProcessException("XML 응답의 전체 건수 조회에 실패했습니다. totalCountPath: " + totalCountPath, e);
		}
		
	}
	
	/**
	 * External API 실행에 필요한 인증 정보를 검증한다.
	 *
	 * @param externalApi 인증 설정이 포함된 External API 정보
	 */
	private void validateAuthentication(ExternalApiDto externalApi) {
		
	    String authType = externalApi.getAuthType();
	    
	    // 1. 인증 방식이 없으면 인증 없음으로 처리한다.
	    if (authType == null || authType.isBlank() || "NONE".equals(authType)) {
	        return;
	    }
	    
	    // 2. 인증 방식별 필수 정보를 확인한다.
	    switch (authType) {
	    
	        case "API_KEY" -> {
	        	
	        	String authLocation = externalApi.getAuthLocation();
	        	
	        	// 1. API Key 전달 위치가 설정되어 있는지 확인한다.
	            if (authLocation == null || authLocation.isBlank()) {
	                throw new ExternalApiProcessException("API Key 전달 위치가 설정되지 않았습니다. externalApiId: " + externalApi.getExternalApiId());
	            }
	            
	            // 2. 지원하는 API Key 전달 위치인지 확인한다.
	            if (!"HEADER".equals(authLocation) && !"QUERY".equals(authLocation)) {

	                throw new ExternalApiProcessException(
	                        "지원하지 않는 API Key 전달 위치입니다. authLocation: "
	                                + authLocation
	                                + ", externalApiId: "
	                                + externalApi.getExternalApiId()
	                );
	            }
	            
	            // 3. API Key 이름과 값을 확인한다.
	            if (externalApi.getAuthKey() == null
	                    || externalApi.getAuthKey().isBlank()
	                    || externalApi.getAuthValue() == null
	                    || externalApi.getAuthValue().isBlank()) {
	            	
	                throw new ExternalApiProcessException("API Key 인증 설정이 올바르지 않습니다. externalApiId: " + externalApi.getExternalApiId());
	            }
	            
	        }
	        
	        case "BEARER" -> {
	        	
	        	// 1. Bearer Token 값이 설정되어 있는지 확인한다.
	            if (externalApi.getAuthValue() == null || externalApi.getAuthValue().isBlank()) {
	                throw new ExternalApiProcessException("Bearer Token이 설정되지 않았습니다. externalApiId: " + externalApi.getExternalApiId());
	            }
	            
	        }
	        
	        case "BASIC" -> {
	        	
	        	// 1. 사용자명이 설정되어 있는지 확인한다.
	            if (externalApi.getAuthUsername() == null || externalApi.getAuthUsername().isBlank()) {
	                throw new ExternalApiProcessException("Basic Auth 사용자명이 설정되지 않았습니다. externalApiId: " + externalApi.getExternalApiId());
	            }
	            
	            // 2. 비밀번호가 설정되어 있는지 확인한다.
	            if (externalApi.getAuthPassword() == null || externalApi.getAuthPassword().isBlank()) {
	                throw new ExternalApiProcessException("Basic Auth 비밀번호가 설정되지 않았습니다. externalApiId: " + externalApi.getExternalApiId());
	            }
	            
	        }
	        
	        default -> throw new ExternalApiProcessException("지원하지 않는 External API 인증 방식입니다. authType: " + authType);
	    }
	    
	}
	
	/**
	 * External API 인증 방식에 따라 요청에 인증 정보를 적용한다.
	 *
	 * @param externalApi 인증 설정이 포함된 External API 정보
	 * @param headers 요청에 적용할 HTTP 헤더 정보
	 * @param queryParams 요청 URL에 적용할 쿼리 파라미터 정보
	 */
	private void applyAuthentication(ExternalApiDto externalApi, Map<String, String> headers, Map<String, String> queryParams) {
		
	    switch (externalApi.getAuthType()) {
	    
	        case "NONE" -> {
	            return;
	        }
	        
	        case "API_KEY" -> {
	            if ("HEADER".equals(externalApi.getAuthLocation())) {
	                headers.put(externalApi.getAuthKey(), externalApi.getAuthValue());
	            } else {
	                queryParams.put(externalApi.getAuthKey(), externalApi.getAuthValue());
	            }
	        }
	        
	        case "BEARER" ->
	            headers.put(HttpHeaders.AUTHORIZATION, "Bearer " + externalApi.getAuthValue());
	            
	        case "BASIC" ->
	            headers.put(
	                    	HttpHeaders.AUTHORIZATION,
	                    	HttpHeaders.encodeBasicAuth(externalApi.getAuthUsername(), externalApi.getAuthPassword(), null)
	                    );
	            
	    }
	    
	}
	
	/**
	 * External API 호출 오류가 재시도 대상인지 확인한다.
	 *
	 * @param e External API 호출 중 발생한 예외
	 * @return 재시도 가능한 오류이면 true, 아니면 false
	 */
	private boolean isRetryable(Exception e) {
		
		// 1. 연결 실패나 응답 시간 초과 등의 통신 오류는 재시도한다.
		if (e instanceof ResourceAccessException) {
			return true;
		}
		
		// 2. HTTP 오류가 아니면 재시도하지 않는다.
		if (!(e instanceof RestClientResponseException responseException)) {
			return false;
		}
		
		// 3. 일시적인 HTTP 오류만 재시도한다.
		int statusCode = responseException.getStatusCode().value();
		
		return statusCode == 408
				|| statusCode == 429
				|| responseException.getStatusCode().is5xxServerError();
	}
	
	/**
	 * 다음 External API 재시도 전 설정된 시간만큼 대기한다.
	 *
	 * @param externalApi 재시도 설정이 포함된 External API 정보
	 * @param attemptNo 현재 호출 시도 횟수
	 */
	private void waitRetryInterval(ExternalApiDto externalApi, int attemptNo) {
		
		long retryIntervalMillis = externalApi.getRetryIntervalSec() * 1000L;
		
		log.info(
				"External API 재시도 대기. externalApiId: {}, apiName: {}, attemptNo: {}, retryIntervalSec: {}",
				externalApi.getExternalApiId(),
				externalApi.getApiName(),
				attemptNo,
				externalApi.getRetryIntervalSec()
		);
		
		try {
			Thread.sleep(retryIntervalMillis);
			
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new ExternalApiProcessException("External API 재시도 대기 중 인터럽트가 발생했습니다.", e);
		}
		
	}
	
	/**
	 * 필수 External API 파라미터의 값을 검증한다.
	 *
	 * @param param External API 파라미터 정보
	 * @param resolvedValue 실제 실행 시 사용할 파라미터 값
	 */
	private void validateRequiredParam(ExternalApiParamDto param, String resolvedValue) {
		
		// 1. 선택 파라미터는 검증하지 않는다.
		if (!"Y".equals(param.getRequiredYn())) {
			return;
		}
		
		// 2. 필수 파라미터의 값이 없으면 예외를 발생시킨다.
		if (resolvedValue == null || resolvedValue.isBlank()) {
			throw new IllegalArgumentException("필수 External API 파라미터 값이 없습니다. " + "paramName: " + param.getParamName());
		}
	}
	
	/**
	 * 요청 URL, 헤더와 본문을 구성하여 External API를 호출한다.
	 *
	 * @param externalApi 호출할 External API 정보
	 * @param headers 요청에 적용할 HTTP 헤더 정보
	 * @param queryParams 요청 URL에 적용할 쿼리 파라미터 정보
	 * @param bodyParams 요청 본문에 적용할 파라미터 정보
	 * @return External API HTTP 응답 정보
	 */
	private ResponseEntity<String> callExternalApi(
			ExternalApiDto externalApi,
			Map<String, String> headers,
			Map<String, String> queryParams,
			Map<String, String> bodyParams) {
		
		// 1. Query Parameter를 포함한 호출 URL을 생성한다.
		UriComponentsBuilder uriBuilder = UriComponentsBuilder.fromUriString(externalApi.getApiUrl());
		
		for (Map.Entry<String, String> entry : queryParams.entrySet()) {
			uriBuilder.queryParam(entry.getKey(), entry.getValue());
		}
		
		URI uri = uriBuilder.build(true).toUri();
		
		// 2. HTTP Header를 생성한다.
		HttpHeaders httpHeaders = new HttpHeaders();
		
		for (Map.Entry<String, String> entry : headers.entrySet()) {
			httpHeaders.set(entry.getKey(), entry.getValue());
		}
		
		// 3. Body가 존재하면 JSON Content-Type을 기본값으로 설정한다.
		if (!bodyParams.isEmpty() && httpHeaders.getContentType() == null) {
			httpHeaders.setContentType(MediaType.APPLICATION_JSON);
		}
		
		// 4. HTTP 요청 객체를 생성한다.
		HttpEntity<?> requestEntity;
		
		if (bodyParams.isEmpty()) {
			requestEntity = new HttpEntity<>(httpHeaders);
			
		} else {
			requestEntity = new HttpEntity<>(bodyParams, httpHeaders);
		}
		
		// 5. 등록된 HTTP Method를 변환한다.
		HttpMethod httpMethod;
		
		try {
			httpMethod = HttpMethod.valueOf(externalApi.getHttpMethod());
			
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException(
					"지원하지 않는 External API HTTP Method입니다. "
							+ "externalApiId: " + externalApi.getExternalApiId()
							+ ", httpMethod: " + externalApi.getHttpMethod(),
					e
			);
		}
		
		// 6. External API를 호출한다.
		return restTemplate.exchange(
				uri,
				httpMethod,
				requestEntity,
				String.class
		);
	}
	
	/**
	 * 검증을 마치고 수집을 시작할 수 있는 실행 정보.
	 *
	 * @param paging 페이징 설정, 페이징 미사용 시 null
	 * @param startPageNo 시작 조합의 시작 페이지 번호. null이면 페이징 설정의 시작 페이지
	 */
	private record PreparedExecution(
			ExternalApiDto externalApi,
			ExternalApiPagingDto paging,
			ExternalApiExecutionLogDto executionLog,
			List<ExternalApiParameterCombinationDto> combinations,
			int startCombinationNo,
			Integer startPageNo) {
	}
	
}

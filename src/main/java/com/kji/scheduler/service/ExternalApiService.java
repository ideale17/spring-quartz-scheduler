package com.kji.scheduler.service;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.quartz.SchedulerException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kji.scheduler.crypto.AesGcmEncryptionService;
import com.kji.scheduler.dto.ExternalApiAuthDto;
import com.kji.scheduler.dto.ExternalApiBasicDto;
import com.kji.scheduler.dto.ExternalApiDto;
import com.kji.scheduler.dto.ExternalApiLimitDto;
import com.kji.scheduler.dto.ExternalApiPagingDto;
import com.kji.scheduler.dto.ExternalApiParamDto;
import com.kji.scheduler.dto.ExternalApiParamRepeatValueDto;
import com.kji.scheduler.dto.ExternalApiRequestDto;
import com.kji.scheduler.dto.ExternalApiSearchDto;
import com.kji.scheduler.dto.JobInfoDto;
import com.kji.scheduler.dto.PageDto;
import com.kji.scheduler.dto.TransformAutoConfigRequestDto;
import com.kji.scheduler.mapper.ExternalApiMapper;
import com.kji.scheduler.mapper.TransformAutoConfigMapper;

@Service
public class ExternalApiService {
	
	private final ExternalApiMapper externalApiMapper;
	private final TransformAutoConfigMapper transformAutoConfigMapper;
	private final DynamicJobService dynamicJobService;
	private final TransformAutoConfigService transformAutoConfigService;
	private final AesGcmEncryptionService encryptionService;
	
	// 실행 1회 최대 요청 수. 반복값 개수와 반복 조합 수의 상한으로도 사용한다.
	private final int maxTotalRequestCount;
	
	public ExternalApiService(
			ExternalApiMapper externalApiMapper,
			TransformAutoConfigMapper transformAutoConfigMapper,
			DynamicJobService dynamicJobService,
			TransformAutoConfigService transformAutoConfigService,
			AesGcmEncryptionService encryptionService,
			@Value("${external-api.max-total-request-count}") int maxTotalRequestCount) {
		this.externalApiMapper = externalApiMapper;
		this.transformAutoConfigMapper = transformAutoConfigMapper;
		this.dynamicJobService = dynamicJobService;
		this.transformAutoConfigService = transformAutoConfigService;
		this.encryptionService = encryptionService;
		this.maxTotalRequestCount = maxTotalRequestCount;
	}
	
	/**
	 * External API 등록·수정 화면에서 사용할 실행 한도를 조회한다.
	 *
	 * @return 실행 1회 최대 요청 수
	 */
	public ExternalApiLimitDto getExternalApiLimits() {
		return new ExternalApiLimitDto(maxTotalRequestCount);
	}
	
	/**
	 * 검색조건을 기준으로 External API 목록을 조회한다.
	 *
	 * @param searchDto External API 검색조건
	 * @return External API 목록
	 * @throws IllegalArgumentException 검색조건이 올바르지 않은 경우
	 */
	public List<ExternalApiDto> getExternalApiList(ExternalApiSearchDto searchDto) {
		
		// 1. 검색조건을 검증한다.
		validateSearchCondition(searchDto);
		
		// 2. 검색조건에 해당하는 전체 External API 목록을 조회한다.
		return externalApiMapper.findExternalApiList(searchDto);
	}
	
	/**
	 * 검색조건을 기준으로 External API 목록을 페이지 단위로 조회한다.
	 *
	 * @param searchDto External API 검색조건과 페이징 정보
	 * @return 현재 페이지의 External API 목록과 페이징 정보
	 * @throws IllegalArgumentException 검색조건이나 페이징 정보가 올바르지 않은 경우
	 */
	public PageDto<ExternalApiDto> getExternalApiPage(ExternalApiSearchDto searchDto) {
		
		// 1. 검색조건과 페이징 정보를 검증한다.
		validateSearchCondition(searchDto);
		
		if (searchDto.getPage() < 1) {
			throw new IllegalArgumentException("페이지 번호는 1 이상이어야 합니다.");
		}
		
		if (searchDto.getSize() < 1 || searchDto.getSize() > 100) {
			throw new IllegalArgumentException("페이지당 조회 건수는 1건 이상 100건 이하여야 합니다.");
		}
		
		// 2. 현재 페이지의 목록과 전체 건수를 조회한다.
		return new PageDto<>(
				externalApiMapper.findExternalApiPage(searchDto),
				externalApiMapper.countExternalApi(searchDto),
				searchDto.getPage(),
				searchDto.getSize()
		);
	}
	
	/**
	 * External API 목록 검색조건을 정리하고 검증한다.
	 *
	 * @param searchDto External API 검색조건
	 * @throws IllegalArgumentException 검색조건이 올바르지 않은 경우
	 */
	private void validateSearchCondition(ExternalApiSearchDto searchDto) {
		
		// 1. API 이름 검색조건을 정리하고 검증한다.
		String apiName = searchDto.getApiName();
		
		if (apiName != null) {
			apiName = apiName.trim();
			
			if (apiName.length() > 100) {
				throw new IllegalArgumentException("API 이름 검색조건은 100자 이하여야 합니다.");
			}
			
			searchDto.setApiName(apiName);
		}
		
		// 2. HTTP Method 검색조건을 검증한다.
		String httpMethod = searchDto.getHttpMethod();
		
		if (httpMethod != null && !httpMethod.isEmpty()
				&& !List.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(httpMethod)) {
			throw new IllegalArgumentException("올바르지 않은 HTTP Method 검색조건입니다.");
		}
		
		// 3. 사용 여부 검색조건을 검증한다.
		String enabled = searchDto.getEnabled();
		
		if (enabled != null && !enabled.isEmpty()
				&& !"Y".equals(enabled) && !"N".equals(enabled)) {
			throw new IllegalArgumentException("올바르지 않은 사용 여부 검색조건입니다.");
		}
	}
	
	/**
	 * External API 정보를 조회하고 인증 비밀값을 복호화한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return 인증 비밀값이 복호화된 External API 정보
	 */
	public ExternalApiDto getExternalApi(Long externalApiId) {
		
		// 1. External API 기본 정보를 조회한다.
		ExternalApiDto externalApi = externalApiMapper.findExternalApi(externalApiId);
		
		// 2. 조회 결과가 없으면 예외를 발생시킨다.
		if (externalApi == null) {
			throw new IllegalArgumentException("존재하지 않는 External API입니다. externalApiId: " + externalApiId);
		}
		
		// 3. External API 인증 비밀값을 복호화한다.
		switch (externalApi.getAuthType()) {		
			case "API_KEY", "BEARER" ->
				externalApi.setAuthValue(encryptionService.decrypt(externalApi.getAuthValue()));
				
			case "BASIC" ->
				externalApi.setAuthPassword(encryptionService.decrypt(externalApi.getAuthPassword()));
				
		}
		
		return externalApi;
	}
	
	/**
	 * 화면에 표시할 External API 상세 정보를 조회한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return 화면용 External API 상세 정보
	 */
	public ExternalApiDto getExternalApiDetail(Long externalApiId) {
		
	    // 1. 화면에 표시할 External API 기본 정보를 조회한다.
	    ExternalApiDto externalApi = externalApiMapper.findExternalApiDetail(externalApiId);
	    
	    // 2. 조회 결과가 없으면 예외를 발생시킨다.
	    if (externalApi == null) {
	        throw new IllegalArgumentException("존재하지 않는 External API입니다. externalApiId: " + externalApiId);
	    }
	    
	    return externalApi;
	}
	
	/**
	 * External API 파라미터 목록을 조회한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return External API 파라미터 목록
	 */
	public List<ExternalApiParamDto> getExternalApiParamList(Long externalApiId) {
		
		// 1. External API 존재 여부를 확인한다.
		getExternalApi(externalApiId);
		
		// 2. External API에 등록된 파라미터 목록을 조회한다.
		List<ExternalApiParamDto> params = externalApiMapper.findExternalApiParamList(externalApiId);
		
		// 3. LIST 유형인 파라미터의 반복 목록을 조회한다.
		for (ExternalApiParamDto param : params) {
			
			if ("LIST".equals(param.getRepeatType())) {
				param.setRepeatValues(externalApiMapper.findExternalApiParamRepeatValues(param.getParamId()));
			} else {
				param.setRepeatValues(new ArrayList<>());
			}
		}
		
		// 4. 반복 목록이 포함된 파라미터 목록을 반환한다.
		return params;
	}
	
	/**
	 * External API 페이징 설정을 조회한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return External API 페이징 설정, 없으면 null
	 */
	public ExternalApiPagingDto getExternalApiPaging(Long externalApiId) {
		
		// 1. External API 존재 여부를 확인한다.
		getExternalApi(externalApiId);
		
		// 2. External API 페이징 설정을 조회한다.
		return externalApiMapper.findExternalApiPaging(externalApiId);
	}
	
	/**
	 * External API와 페이징 설정, 파라미터, 자동 가공 설정을 등록한다.
	 *
	 * @param request External API 등록 요청 정보
	 * @return 생성된 External API 식별자
	 */
	@Transactional
	public Long createExternalApi(ExternalApiRequestDto request) {
		
		// 1. 등록 요청 정보를 검증한다.
		if (request == null || request.getExternalApi() == null) {
			throw new IllegalArgumentException("External API 등록 정보가 없습니다.");
		}
		
		ExternalApiDto externalApi = request.getExternalApi();
		
		// 2. External API 기본 정보를 검증한다.
		if (externalApi.getApiName() == null || externalApi.getApiName().isBlank()) {
			throw new IllegalArgumentException("External API 이름은 필수입니다.");
		}
		
		// 3. External API URL을 검증한다.
		validateExternalApiUrl(externalApi.getApiUrl());
		
		// 4. External API 메소드를 검증한다.
		validateHttpMethod(externalApi.getHttpMethod());
		
		// 4. 사용 여부가 없으면 기본값 Y를 설정한다.
		if (externalApi.getEnabled() == null || externalApi.getEnabled().isBlank()) {
			externalApi.setEnabled("Y");
		}
		
		// 5. 재시도 설정을 검증하고 기본값을 설정한다.
		validateRetryPolicy(externalApi);
		
		// 6. 복사 등록이면 비워 둔 인증 비밀값을 원본 값으로 채운다.
		if (request.getCopySourceExternalApiId() != null) {
			applyCopySourceSecret(externalApi, request.getCopySourceExternalApiId());
		}
		
		// 6-1. 인증 설정을 검증하고 기본값을 설정한다.
		validateAuth(externalApi);
		
		// 7. 파라미터별 반복 설정과 전체 조합 수를 검증한다.
		validateExternalApiParams(request.getParams());

		// 8. 인증 방식에 따라 인증 정보를 암호화한다.
		switch (externalApi.getAuthType()) {
			case "API_KEY", "BEARER" ->
				externalApi.setAuthValue(encryptionService.encrypt(externalApi.getAuthValue()));
				
			case "BASIC" ->
				externalApi.setAuthPassword(encryptionService.encrypt(externalApi.getAuthPassword()));
		}
		
		// 9. External API 기본 정보를 등록한다.
		int insertCount = externalApiMapper.insertExternalApi(externalApi);

		if (insertCount != 1) {
			throw new IllegalStateException("External API 등록에 실패했습니다.");
		}
		
		// 10. 생성된 External API 식별자를 확인한다.
		Long externalApiId = externalApi.getExternalApiId();
		
		if (externalApiId == null) {
			throw new IllegalStateException("External API 식별자 생성에 실패했습니다.");
		}
		
		// 11. 페이징 설정이 있으면 등록한다.
		ExternalApiPagingDto paging = request.getPaging();
		
		if (paging != null) {
			
			// 11-1. External API 식별자를 설정한다.
			paging.setExternalApiId(externalApiId);
			
			// 11-2. 페이징 설정을 검증하고 기본값을 설정한다.
			validatePaging(paging);
			
			// 11-3. 페이징 설정을 등록한다.
			int pagingInsertCount = externalApiMapper.insertExternalApiPaging(paging);
			
			if (pagingInsertCount != 1) {
				throw new IllegalStateException("External API 페이징 설정 등록에 실패했습니다.");
			}
			
		}
		
		// 12. External API 파라미터와 반복 목록을 등록한다.
		if (request.getParams() != null) {
			
			for (ExternalApiParamDto param : request.getParams()) {
				
				// 12-1. 파라미터와 반복 목록 값을 함께 저장한다.
				saveExternalApiParam(externalApiId, param);
			}
			
		}
		
		// 13. 자동 가공 설정이 있으면 같은 트랜잭션에서 검증하고 등록한다.
		// 검증에 실패하면 External API 등록도 함께 롤백된다.
		if (request.getAutoConfigs() != null && !request.getAutoConfigs().isEmpty()) {
			
			TransformAutoConfigRequestDto autoConfigRequest = new TransformAutoConfigRequestDto();
			autoConfigRequest.setConfigs(request.getAutoConfigs());
			
			transformAutoConfigService.updateTransformAutoConfigs(externalApiId, autoConfigRequest);
		}
		
		// 14. 생성된 External API 식별자를 반환한다.
		return externalApiId;
	}
	
	/**
	 * 복사 등록 시 인증 방식이 원본과 같고 비밀값을 입력하지 않은 경우 원본 비밀값을 사용한다.
	 * 화면 조회 API는 비밀값을 내려주지 않으므로 서버에서 원본 값을 채운다.
	 *
	 * @param externalApi 등록할 External API 정보
	 * @param sourceExternalApiId 복사 원본 External API 식별자
	 */
	private void applyCopySourceSecret(ExternalApiDto externalApi, Long sourceExternalApiId) {
		
		// 1. 복사 원본을 조회하고 비밀값을 복호화한다.
		ExternalApiDto source = getExternalApi(sourceExternalApiId);
		
		// 2. 인증 방식이 다르면 원본 비밀값을 사용하지 않는다.
		if (source.getAuthType() == null || !source.getAuthType().equals(externalApi.getAuthType())) {
			return;
		}
		
		// 3. 비워 둔 비밀값만 원본 값으로 채운다.
		switch (externalApi.getAuthType()) {
			case "API_KEY", "BEARER" -> {
				if (externalApi.getAuthValue() == null || externalApi.getAuthValue().isBlank()) {
					externalApi.setAuthValue(source.getAuthValue());
				}
			}
			case "BASIC" -> {
				if (externalApi.getAuthPassword() == null || externalApi.getAuthPassword().isBlank()) {
					externalApi.setAuthPassword(source.getAuthPassword());
				}
			}
			default -> {
				// 인증 없음은 채울 비밀값이 없다.
			}
		}
	}
	
	/**
	 * External API 기본 정보를 수정한다.
	 *
	 * @param externalApiId External API 식별자
	 * @param basic External API 기본 정보
	 */
	public void updateExternalApiBasic(Long externalApiId, ExternalApiBasicDto basic) {
		
		// 1. 수정 대상 External API 존재 여부를 확인한다.
		getExternalApi(externalApiId);
		
		// 2. 수정 요청 정보를 검증한다.
		if (basic == null) {
			throw new IllegalArgumentException("External API 기본 수정 정보가 없습니다.");
		}
		
		if (basic.getApiName() == null || basic.getApiName().isBlank()) {
			throw new IllegalArgumentException("External API 이름은 필수입니다.");
		}
		
		// 3. External API URL을 검증한다.
		validateExternalApiUrl(basic.getApiUrl());
		
		// 4. External API 메소드를 검증한다.
		validateHttpMethod(basic.getHttpMethod());
		
		// 5. 사용 여부가 없으면 기본값 Y를 설정한다.
		if (basic.getEnabled() == null || basic.getEnabled().isBlank()) {
			basic.setEnabled("Y");
		}
		
		// 6. 재시도 설정을 검증하고 기본값을 설정한다.
		validateRetryPolicy(basic);
		
		// 7. External API 기본 정보를 수정한다.
		int updateCount = externalApiMapper.updateExternalApiBasic(externalApiId, basic);
		
		// 8. 수정 결과를 확인한다.
		if (updateCount != 1) {
			throw new IllegalStateException("External API 기본 정보 수정에 실패했습니다.");
		}
		
	}
	
	/**
	 * External API 인증 정보를 검증하고 비밀값을 암호화하여 수정한다.
	 *
	 * @param externalApiId External API 식별자
	 * @param auth External API 인증 수정 정보
	 */
	public void updateExternalApiAuth(Long externalApiId, ExternalApiAuthDto auth) {
		
		// 1. 수정 대상 External API 정보를 조회한다.
		ExternalApiDto savedExternalApi = getExternalApi(externalApiId);
		
		// 2. 수정 요청 정보를 검증한다.
		if (auth == null) {
			throw new IllegalArgumentException("External API 인증 수정 정보가 없습니다.");
		}
		
		// 3. 인증 방식이 동일하고 인증 정보를 새로 입력하지 않은 경우 기존 값을 유지한다.
		if (savedExternalApi.getAuthType() != null
				&& savedExternalApi.getAuthType().equals(auth.getAuthType())) {
			
			if ("API_KEY".equals(auth.getAuthType()) && (auth.getAuthValue() == null || auth.getAuthValue().isBlank())) {
				auth.setAuthValue(savedExternalApi.getAuthValue());
			}
			
			if ("BEARER".equals(auth.getAuthType()) && (auth.getAuthValue() == null || auth.getAuthValue().isBlank())) {
				auth.setAuthValue(savedExternalApi.getAuthValue());
			}
			
			if ("BASIC".equals(auth.getAuthType()) && (auth.getAuthPassword() == null || auth.getAuthPassword().isBlank())) {
				auth.setAuthPassword(savedExternalApi.getAuthPassword());
			}
		}
		
		// 4. 인증 설정을 검증하고 사용하지 않는 값을 초기화한다.
		validateAuth(auth);
		
		// 5. 인증 방식에 따라 인증 정보를 암호화한다.
		switch (auth.getAuthType()) {
			case "API_KEY", "BEARER" ->
				auth.setAuthValue(encryptionService.encrypt(auth.getAuthValue()));
				
			case "BASIC" ->
				auth.setAuthPassword(encryptionService.encrypt(auth.getAuthPassword()));
		}
		
		// 6. External API 인증 정보를 수정한다.
		int updateCount = externalApiMapper.updateExternalApiAuth(externalApiId, auth);
		
		// 7. 수정 결과를 확인한다.
		if (updateCount != 1) {
			throw new IllegalStateException("External API 인증 정보 수정에 실패했습니다.");
		}
		
	}
	
	/**
	 * External API 페이징 설정을 등록하거나 수정한다.
	 *
	 * @param externalApiId External API 식별자
	 * @param paging External API 페이징 설정
	 */
	@Transactional
	public void saveExternalApiPaging(Long externalApiId, ExternalApiPagingDto paging) {
		
		// 1. External API 존재 여부를 확인한다.
		getExternalApi(externalApiId);
		
		// 2. 페이징 설정 정보를 검증한다.
		if (paging == null) {
			throw new IllegalArgumentException("External API 페이징 설정 정보가 없습니다.");
		}
		
		// 3. External API 식별자를 설정한다.
		paging.setExternalApiId(externalApiId);
		
		// 4. 페이징 설정을 검증하고 기본값을 설정한다.
		validatePaging(paging);
		
		// 5. 기존 페이징 설정을 조회한다.
		ExternalApiPagingDto savedPaging = externalApiMapper.findExternalApiPaging(externalApiId);
		
		int saveCount;
		
		// 6. 기존 설정이 없으면 신규 등록한다.
		if (savedPaging == null) {
			saveCount = externalApiMapper.insertExternalApiPaging(paging);
			
		// 7. 기존 설정이 있으면 수정한다.
		} else {
			saveCount = externalApiMapper.updateExternalApiPaging(paging);
		}
		
		// 8. 저장 결과를 확인한다.
		if (saveCount != 1) {
			throw new IllegalStateException("External API 페이징 설정 저장에 실패했습니다.");
		}
	}
	
	/**
	 * External API의 기존 파라미터를 전달받은 목록으로 교체한다.
	 *
	 * @param externalApiId External API 식별자
	 * @param params 교체할 External API 파라미터 목록
	 */
	@Transactional
	public void updateExternalApiParams(Long externalApiId, List<ExternalApiParamDto> params) {
		
		// 1. 수정 대상 External API 존재 여부를 확인한다.
		getExternalApi(externalApiId);
		
		// 2. 기존 파라미터를 지우기 전에 새 반복 설정과 전체 조합 수를 검증한다.
		validateExternalApiParams(params);

		// 3. 기존 External API 파라미터를 모두 삭제한다.
		// 연결된 반복 목록 값은 외래키 설정에 따라 함께 삭제된다.
		externalApiMapper.deleteExternalApiParams(externalApiId);
		
		// 4. 수정할 파라미터가 없으면 삭제 상태로 종료한다.
		if (params == null || params.isEmpty()) {
			return;
		}
		
		// 5. 전달받은 파라미터와 반복 목록을 다시 등록한다.
		for (ExternalApiParamDto param : params) {
			saveExternalApiParam(externalApiId, param);
		}
	}
	
	// 저장 전에 기존 파라미터 검증과 전체 조합 수 검증을 수행한다.
	private void validateExternalApiParams(List<ExternalApiParamDto> params) {
		if (params == null) return;

		long combinationCount = 1;
		for (ExternalApiParamDto param : params) {
			validateExternalApiParamOffset(param);
			combinationCount *= validateExternalApiParamRepeat(param);
			ExternalApiParameterCombinationService.validateCombinationCount(combinationCount, maxTotalRequestCount);
		}
	}

	/**
	 * External API 파라미터와 반복 목록 값을 저장한다.
	 *
	 * @param externalApiId External API 식별자
	 * @param param 저장할 파라미터 설정
	 */
	private void saveExternalApiParam(Long externalApiId, ExternalApiParamDto param) {
		
		// 1. External API 식별자를 설정한다.
		param.setExternalApiId(externalApiId);
		
		// 2. 파라미터 기본값을 설정한다.
		if (param.getRequiredYn() == null || param.getRequiredYn().isBlank()) {
			param.setRequiredYn("N");
		}
		
		if (param.getSortOrder() == null) {
			param.setSortOrder(0);
		}
		
		// 3. External API 파라미터를 저장한다.
		int insertCount = externalApiMapper.insertExternalApiParam(param);
		
		if (insertCount != 1 || param.getParamId() == null) {
			throw new IllegalStateException("External API 파라미터 저장에 실패했습니다. paramName: " + param.getParamName());
		}
		
		// 4. LIST 방식이 아니면 반복 목록 저장을 종료한다.
		if (!"LIST".equals(param.getRepeatType())) {
			return;
		}
		
		// 5. 반복 목록 값을 저장한다.
		for (ExternalApiParamRepeatValueDto repeatValue : param.getRepeatValues()) {
			
			repeatValue.setParamId(param.getParamId());
			
			int repeatInsertCount = externalApiMapper.insertExternalApiParamRepeatValue(repeatValue);
			
			if (repeatInsertCount != 1) {
				throw new IllegalStateException("External API 반복 목록 저장에 실패했습니다. paramName: " + param.getParamName());
			}
		}
	}
	
	/**
	 * Job 참조 여부를 확인하고 External API와 관련 설정을 삭제한다.
	 *
	 * @param externalApiId External API 식별자
	 * @throws SchedulerException External API를 참조하는 Job 조회 중 Quartz 오류가 발생한 경우
	 */
	@Transactional
	public void deleteExternalApi(Long externalApiId) throws SchedulerException {
		
		// 1. 삭제 대상 External API 존재 여부를 확인한다.
		getExternalApi(externalApiId);
		
		// 2. 해당 External API를 사용하는 Quartz Job을 조회한다.
		List<JobInfoDto> usingJobs = dynamicJobService.getJobsUsingExternalApi(externalApiId);
		
		// 3. 사용 중인 Job이 존재하면 삭제를 차단한다.
		if (!usingJobs.isEmpty()) {
			JobInfoDto usingJob = usingJobs.get(0);
			throw new IllegalStateException(
					"External API를 사용하는 Job이 존재하여 삭제할 수 없습니다. jobName: "
							+ usingJob.getJobName() + ", jobGroup: " + usingJob.getJobGroup());
		}
		
		// 4. 수집된 Raw Data가 존재하면 삭제를 차단한다.
		if (externalApiMapper.existsRawDataByExternalApiId(externalApiId)) {
		    throw new IllegalStateException(
		            "수집된 데이터가 존재하여 External API를 삭제할 수 없습니다. 사용 여부를 '미사용'으로 변경해주세요.");
		}
		
		// 5. 실행 이력이 존재하면 삭제를 차단한다.
		if (externalApiMapper.existsExecutionHistoryByExternalApiId(externalApiId)) {
			throw new IllegalStateException(
					"실행 이력이 존재하여 External API를 삭제할 수 없습니다. 사용 여부를 '미사용'으로 변경해주세요.");
		}
		
		// 6. External API에 연결된 자동 가공 규칙 설정을 삭제한다.
		transformAutoConfigMapper.deleteTransformAutoConfigs(externalApiId);
		
		// 7. External API 파라미터를 삭제한다.
		externalApiMapper.deleteExternalApiParams(externalApiId);
		
		// 8. External API 페이징 설정을 삭제한다.
		externalApiMapper.deleteExternalApiPaging(externalApiId);
		
		// 9. External API 기본 정보를 삭제한다.
		int deleteCount = externalApiMapper.deleteExternalApi(externalApiId);
		
		if (deleteCount != 1) {
			throw new IllegalStateException("External API 삭제에 실패했습니다.");
		}
		
	}
	
	/**
	 * External API 페이징 설정을 삭제한다.
	 *
	 * @param externalApiId External API 식별자
	 */
	@Transactional
	public void deleteExternalApiPaging(Long externalApiId) {
		
		// 1. External API 존재 여부를 확인한다.
		getExternalApi(externalApiId);
		
		// 2. 기존 페이징 설정을 조회한다.
		ExternalApiPagingDto savedPaging = externalApiMapper.findExternalApiPaging(externalApiId);
		
		// 3. 페이징 설정이 없으면 정상 종료한다.
		if (savedPaging == null) {
			return;
		}
		
		// 4. 페이징 설정을 삭제한다.
		int deleteCount = externalApiMapper.deleteExternalApiPaging(externalApiId);
		
		// 5. 삭제 결과를 확인한다.
		if (deleteCount != 1) {
			throw new IllegalStateException("External API 페이징 설정 삭제에 실패했습니다.");
		}
		
	}
	
	/**
	 * External API 재시도 설정을 검증하고 기본값을 설정한다.
	 *
	 * @param externalApi 재시도 설정을 검증할 External API 정보
	 */
	private void validateRetryPolicy(ExternalApiDto externalApi) {
		
		// 1. 재시도 사용 여부가 없으면 기본값 N을 설정한다.
		if (externalApi.getRetryEnabled() == null || externalApi.getRetryEnabled().isBlank()) {
			externalApi.setRetryEnabled("N");
		}
		
		// 2. 재시도 사용 여부 값을 검증한다.
		if (!"Y".equals(externalApi.getRetryEnabled()) && !"N".equals(externalApi.getRetryEnabled())) {
			throw new IllegalArgumentException("재시도 사용 여부는 Y 또는 N이어야 합니다. retryEnabled: " + externalApi.getRetryEnabled());
		}
		
		// 3. 재시도를 사용하지 않으면 재시도 관련 값을 0으로 초기화한다.
		if ("N".equals(externalApi.getRetryEnabled())) {
			externalApi.setMaxRetryCount(0);
			externalApi.setRetryIntervalSec(0);
			return;
		}
		
		// 4. 최대 재시도 횟수를 검증한다.
		if (externalApi.getMaxRetryCount() == null || externalApi.getMaxRetryCount() <= 0) {
			throw new IllegalArgumentException("재시도를 사용하는 경우 최대 재시도 횟수는 1 이상이어야 합니다.");
		}
		
		// 5. 재시도 간격을 검증한다.
		if (externalApi.getRetryIntervalSec() == null || externalApi.getRetryIntervalSec() <= 0) {
			throw new IllegalArgumentException("재시도를 사용하는 경우 재시도 간격은 1초 이상이어야 합니다.");
		}
		
	}
	
	/**
	 * External API 인증 설정을 검증하고 기본값과 미사용 항목을 설정한다.
	 *
	 * @param externalApi 인증 설정을 검증할 External API 정보
	 */
	private void validateAuth(ExternalApiDto externalApi) {
	    
	    // 1. 인증 방식이 없으면 인증 없음으로 설정한다.
	    if (externalApi.getAuthType() == null || externalApi.getAuthType().isBlank()) {
	        externalApi.setAuthType("NONE");
	    }
	    
	    // 2. 인증 방식에 따라 필요한 값을 검증한다.
	    switch (externalApi.getAuthType()) {
	    
		    case "NONE":
		        externalApi.setAuthLocation(null);
		        externalApi.setAuthKey(null);
		        externalApi.setAuthValue(null);
		        externalApi.setAuthUsername(null);
		        externalApi.setAuthPassword(null);
		        break;
		        
		    case "API_KEY":
		        if (externalApi.getAuthLocation() == null || externalApi.getAuthLocation().isBlank()) {
		            throw new IllegalArgumentException("API Key 인증은 전달 위치가 필수입니다.");
		        }
		        
		        if (!"HEADER".equals(externalApi.getAuthLocation()) && !"QUERY".equals(externalApi.getAuthLocation())) {
		            throw new IllegalArgumentException("API Key 전달 위치는 HEADER 또는 QUERY여야 합니다. authLocation: " + externalApi.getAuthLocation());
		        }
		        
		        if (externalApi.getAuthKey() == null || externalApi.getAuthKey().isBlank()) {
		            throw new IllegalArgumentException("API Key 인증은 Key 이름이 필수입니다.");
		        }
		        
		        if (externalApi.getAuthValue() == null || externalApi.getAuthValue().isBlank()) {
		            throw new IllegalArgumentException("API Key 인증은 Key 값이 필수입니다.");
		        }
		        
		        externalApi.setAuthUsername(null);
		        externalApi.setAuthPassword(null);
		        break;
		        
		    case "BEARER":
		        if (externalApi.getAuthValue() == null || externalApi.getAuthValue().isBlank()) {
		            throw new IllegalArgumentException("Bearer Token 인증은 Token 값이 필수입니다.");
		        }
		        
		        externalApi.setAuthLocation(null);
		        externalApi.setAuthKey(null);
		        externalApi.setAuthUsername(null);
		        externalApi.setAuthPassword(null);
		        break;
		        
		    case "BASIC":
		        if (externalApi.getAuthUsername() == null || externalApi.getAuthUsername().isBlank()) {
		            throw new IllegalArgumentException("Basic Auth는 사용자명이 필수입니다.");
		        }
		        
		        if (externalApi.getAuthPassword() == null || externalApi.getAuthPassword().isBlank()) {
		            throw new IllegalArgumentException("Basic Auth는 비밀번호가 필수입니다.");
		        }
		        
		        externalApi.setAuthLocation(null);
		        externalApi.setAuthKey(null);
		        externalApi.setAuthValue(null);
		        break;
		        
		    default:
		        throw new IllegalArgumentException(
		                "지원하지 않는 인증 방식입니다. authType: " + externalApi.getAuthType());
	    }
	}
	
	/**
	 * External API 기본 정보의 재시도 설정을 검증하고 기본값을 설정한다.
	 *
	 * @param basic External API 기본 정보
	 */
	private void validateRetryPolicy(ExternalApiBasicDto basic) {
		
		// 1. 재시도 사용 여부가 없으면 기본값 N을 설정한다.
		if (basic.getRetryEnabled() == null || basic.getRetryEnabled().isBlank()) {
			basic.setRetryEnabled("N");
		}
		
		// 2. 재시도 사용 여부 값을 검증한다.
		if (!"Y".equals(basic.getRetryEnabled()) && !"N".equals(basic.getRetryEnabled())) {
			throw new IllegalArgumentException("재시도 사용 여부는 Y 또는 N이어야 합니다. retryEnabled: " + basic.getRetryEnabled());
		}
		
		// 3. 재시도를 사용하지 않으면 재시도 관련 값을 0으로 초기화한다.
		if ("N".equals(basic.getRetryEnabled())) {
			basic.setMaxRetryCount(0);
			basic.setRetryIntervalSec(0);
			return;
		}
		
		// 4. 최대 재시도 횟수를 검증한다.
		if (basic.getMaxRetryCount() == null || basic.getMaxRetryCount() <= 0) {
			throw new IllegalArgumentException("재시도를 사용하는 경우 최대 재시도 횟수는 1 이상이어야 합니다.");
		}
		
		// 5. 재시도 간격을 검증한다.
		if (basic.getRetryIntervalSec() == null || basic.getRetryIntervalSec() <= 0) {
			throw new IllegalArgumentException("재시도를 사용하는 경우 재시도 간격은 1초 이상이어야 합니다.");
		}
		
	}
	
	/**
	 * External API 인증 수정 정보를 검증하고 기본값과 미사용 항목을 설정한다.
	 *
	 * @param auth External API 인증 수정 정보
	 */
	private void validateAuth(ExternalApiAuthDto auth) {
		
		// 1. 인증 방식이 없으면 인증 없음으로 설정한다.
		if (auth.getAuthType() == null || auth.getAuthType().isBlank()) {
			auth.setAuthType("NONE");
		}
		
		// 2. 인증 방식에 따라 필요한 값을 검증한다.
		switch (auth.getAuthType()) {
		
			case "NONE":
				auth.setAuthLocation(null);
				auth.setAuthKey(null);
				auth.setAuthValue(null);
				auth.setAuthUsername(null);
				auth.setAuthPassword(null);
				break;
				
			case "API_KEY":
				if (auth.getAuthLocation() == null || auth.getAuthLocation().isBlank()) {
					throw new IllegalArgumentException("API Key 인증은 전달 위치가 필수입니다.");
				}
				
				if (!"HEADER".equals(auth.getAuthLocation()) && !"QUERY".equals(auth.getAuthLocation())) {
					throw new IllegalArgumentException("API Key 전달 위치는 HEADER 또는 QUERY여야 합니다. authLocation: " + auth.getAuthLocation());
				}
				
				if (auth.getAuthKey() == null || auth.getAuthKey().isBlank()) {
					throw new IllegalArgumentException("API Key 인증은 Key 이름이 필수입니다.");
				}
				
				if (auth.getAuthValue() == null || auth.getAuthValue().isBlank()) {
					throw new IllegalArgumentException("API Key 인증은 Key 값이 필수입니다.");
				}
				
				auth.setAuthUsername(null);
				auth.setAuthPassword(null);
				break;
				
			case "BEARER":
				if (auth.getAuthValue() == null || auth.getAuthValue().isBlank()) {
					throw new IllegalArgumentException("Bearer Token 인증은 Token 값이 필수입니다.");
				}
				
				auth.setAuthLocation(null);
				auth.setAuthKey(null);
				auth.setAuthUsername(null);
				auth.setAuthPassword(null);
				break;
				
			case "BASIC":
				if (auth.getAuthUsername() == null || auth.getAuthUsername().isBlank()) {
					
					throw new IllegalArgumentException("Basic Auth는 사용자명이 필수입니다.");
				}
				
				if (auth.getAuthPassword() == null || auth.getAuthPassword().isBlank()) {
					
					throw new IllegalArgumentException("Basic Auth는 비밀번호가 필수입니다.");
				}
				
				auth.setAuthLocation(null);
				auth.setAuthKey(null);
				auth.setAuthValue(null);
				break;
				
			default:
				throw new IllegalArgumentException("지원하지 않는 인증 방식입니다. authType: " + auth.getAuthType());
				
		}
		
	}
	
	/**
	 * External API 파라미터의 날짜·시간 오프셋 설정을 검증한다.
	 *
	 * @param param 검증할 External API 파라미터
	 * @throws IllegalArgumentException 오프셋 설정이 올바르지 않은 경우
	 */
	private void validateExternalApiParamOffset(ExternalApiParamDto param) {
		
		// 1. 파라미터 정보가 없으면 예외를 발생시킨다.
		if (param == null) {
			throw new IllegalArgumentException("External API 파라미터 정보가 없습니다.");
		}
		
		// 2. 고정값 유형은 오프셋 설정을 사용하지 않는다.
		String valueType = param.getValueType();
		
		if ("STATIC".equals(valueType)) {
			param.setOffsetUnit(null);
			param.setOffsetValue(0);
			return;
		}
		
		// 3. 지원하는 동적 파라미터 유형인지 확인한다.
		if (!List.of("CURRENT_DATE", "CURRENT_TIME", "CURRENT_DATETIME").contains(valueType)) {
			throw new IllegalArgumentException("지원하지 않는 External API 파라미터 값 유형입니다. "
					+ "paramName: " + param.getParamName() + ", valueType: " + valueType);
		}
		
		// 4. 오프셋 단위가 없으면 이동 값을 확인하고 기본값을 설정한다.
		String offsetUnit = param.getOffsetUnit();
		Integer offsetValue = param.getOffsetValue();
		
		if (offsetUnit == null || offsetUnit.isBlank()) {
			
			if (offsetValue != null && offsetValue != 0) {
				throw new IllegalArgumentException("날짜·시간 이동 값이 설정된 경우 이동 단위도 필요합니다. "
						+ "paramName: " + param.getParamName());
			}
			
			param.setOffsetUnit(null);
			param.setOffsetValue(0);
			return;
		}
		
		// 5. 이동 값이 설정되어 있는지 확인한다.
		if (offsetValue == null) {
			throw new IllegalArgumentException("날짜·시간 이동 값을 입력해주세요. "
					+ "paramName: " + param.getParamName());
		}
		
		// 6. 이동 값의 허용 범위를 확인한다.
		if (offsetValue < -10000 || offsetValue > 10000) {
			throw new IllegalArgumentException("날짜·시간 이동 값은 -10000부터 10000까지 입력할 수 있습니다. "
					+ "paramName: " + param.getParamName());
		}
		
		// 7. 값 유형에 따라 허용하는 이동 단위를 검증한다.
		boolean validUnit = switch (valueType) {
		
			case "CURRENT_DATE" -> List.of("DAY", "MONTH", "YEAR").contains(offsetUnit);
			
			case "CURRENT_TIME" -> List.of("MINUTE", "HOUR").contains(offsetUnit);
			
			case "CURRENT_DATETIME" -> List.of("MINUTE", "HOUR", "DAY", "MONTH", "YEAR").contains(offsetUnit);
			
			default -> false;
		};
		
		if (!validUnit) {
			throw new IllegalArgumentException("파라미터 값 유형에 사용할 수 없는 날짜·시간 이동 단위입니다. "
					+ "paramName: " + param.getParamName()
					+ ", valueType: " + valueType
					+ ", offsetUnit: " + offsetUnit);
		}
	}
	
	/**
	 * External API 페이징 설정을 검증하고 기본값을 설정한다.
	 *
	 * @param paging External API 페이징 설정
	 */
	private void validatePaging(ExternalApiPagingDto paging) {
		
		// 1. 사용 여부가 없으면 기본값 Y를 설정한다.
		if (paging.getEnabled() == null || paging.getEnabled().isBlank()) {
			paging.setEnabled("Y");
		}
		
		// 2. 사용 여부를 검증한다.
		if (!"Y".equals(paging.getEnabled()) && !"N".equals(paging.getEnabled())) {
			throw new IllegalArgumentException("페이징 사용 여부는 Y 또는 N이어야 합니다. enabled: " + paging.getEnabled());
		}
		
		// 3. 페이징 방식을 검증한다.
		if (!"PAGE".equals(paging.getPaginationType())) {
			throw new IllegalArgumentException("현재 지원하는 페이징 방식은 PAGE입니다. paginationType: " + paging.getPaginationType());
		}
		
		// 4. 페이징 종료 조건을 검증한다.
		if (!"TOTAL_COUNT".equals(paging.getTerminationType())) {
			throw new IllegalArgumentException("현재 지원하는 페이징 종료 조건은 TOTAL_COUNT입니다. terminationType: " + paging.getTerminationType());
		}
		
		// 5. 페이지 번호 파라미터 위치를 검증한다.
		if (!"QUERY".equals(paging.getPageParamLocation()) && !"BODY".equals(paging.getPageParamLocation())) {
			throw new IllegalArgumentException("페이지 번호 파라미터 위치는 QUERY 또는 BODY여야 합니다.");
		}
		
		// 6. 페이지 번호 파라미터 이름을 검증한다.
		if (paging.getPageParamName() == null || paging.getPageParamName().isBlank()) {
			throw new IllegalArgumentException("페이지 번호 파라미터 이름은 필수입니다.");
		}
		
		// 7. 시작 페이지 번호를 검증한다.
		if (paging.getPageStart() == null) {
			paging.setPageStart(1);
		}
		
		if (paging.getPageStart() < 0) {
			throw new IllegalArgumentException("시작 페이지 번호는 0 이상이어야 합니다.");
		}
		
		// 8. 페이지 크기 파라미터 위치를 검증한다.
		if (!"QUERY".equals(paging.getSizeParamLocation()) && !"BODY".equals(paging.getSizeParamLocation())) {
			throw new IllegalArgumentException("페이지 크기 파라미터 위치는 QUERY 또는 BODY여야 합니다.");
		}
		
		// 9. 페이지 크기 파라미터 이름을 검증한다.
		if (paging.getSizeParamName() == null || paging.getSizeParamName().isBlank()) {
			throw new IllegalArgumentException("페이지 크기 파라미터 이름은 필수입니다.");
		}
		
		// 10. 페이지 크기를 검증한다.
		if (paging.getPageSize() == null || paging.getPageSize() <= 0) {
			throw new IllegalArgumentException("페이지 크기는 1 이상이어야 합니다.");
		}
		
		// 11. 전체 건수 경로를 검증한다.
		if (paging.getTotalCountPath() == null || paging.getTotalCountPath().isBlank()) {
			throw new IllegalArgumentException("전체 건수 경로는 필수입니다.");
		}
		
		// 12. 최대 요청 횟수 기본값을 설정한다.
		if (paging.getMaxRequestCount() == null) {
			paging.setMaxRequestCount(100);
		}
		
		// 13. 최대 요청 횟수를 검증한다.
		if (paging.getMaxRequestCount() <= 0) {
			throw new IllegalArgumentException("최대 요청 횟수는 1 이상이어야 합니다.");
		}
		
	}
	
	/**
	 * External API URL의 형식, 프로토콜과 호스트 주소를 검증한다.
	 *
	 * @param apiUrl 검증할 External API URL
	 */
	public void validateExternalApiUrl(String apiUrl) {
		
		// 1. URL 필수값을 확인한다.
		if (apiUrl == null || apiUrl.isBlank()) {
			throw new IllegalArgumentException("외부 API URL은 필수입니다.");
		}
		
		URI uri;
		
		// 2. URL 형식을 확인한다.
		try {
			uri = new URI(apiUrl);
		} catch (URISyntaxException e) {
			throw new IllegalArgumentException("외부 API URL 형식이 올바르지 않습니다.", e);
		}
		
		// 3. HTTP 또는 HTTPS 프로토콜만 허용한다.
		String scheme = uri.getScheme();
		
		if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
			throw new IllegalArgumentException("외부 API URL은 HTTP 또는 HTTPS만 사용할 수 있습니다.");
		}
		
		// 4. Host가 존재하는지 확인한다.
		String host = uri.getHost();
		
		if (host == null || host.isBlank()) {
			throw new IllegalArgumentException("외부 API URL의 Host가 올바르지 않습니다.");
		}
		
		// 5. Host가 내부 또는 로컬 주소를 가리키는지 확인한다.
		try {
			InetAddress[] addresses = InetAddress.getAllByName(host);
			
			for (InetAddress address : addresses) {
				if (address.isAnyLocalAddress()
						|| address.isLoopbackAddress()
						|| address.isLinkLocalAddress()
						|| address.isSiteLocalAddress()
						|| address.isMulticastAddress()) {
					
					throw new IllegalArgumentException(
							"내부 또는 로컬 네트워크 주소는 외부 API URL로 사용할 수 없습니다."
					);
				}
			}
			
		} catch (UnknownHostException e) {
			throw new IllegalArgumentException("외부 API URL의 Host를 확인할 수 없습니다.", e);
		}
	}
	
	/**
	 * External API의 HTTP 메서드를 검증한다.
	 *
	 * @param httpMethod 검증할 HTTP 메서드
	 */
	private void validateHttpMethod(String httpMethod) {
		
		// 1. HTTP Method 필수값을 확인한다.
		if (httpMethod == null || httpMethod.isBlank()) {
			throw new IllegalArgumentException("HTTP Method는 필수입니다.");
		}
		
		// 2. 지원하는 HTTP Method인지 확인한다.
		if (!List.of("GET", "POST", "PUT", "PATCH", "DELETE").contains(httpMethod)) {
			throw new IllegalArgumentException("지원하지 않는 HTTP Method입니다. httpMethod: " + httpMethod);
		}
		
	}
	
	/**
	 * External API 파라미터의 반복 설정을 검증한다.
	 *
	 * @param param 검증할 파라미터
	 * @return 파라미터가 생성하는 값의 수
	 * @throws IllegalArgumentException 반복 설정이 올바르지 않은 경우
	 */
	private long validateExternalApiParamRepeat(ExternalApiParamDto param) {
		
		// 1. 반복 방식이 없으면 기존 단일 값 방식으로 설정한다.
		String repeatType = param.getRepeatType();
		
		if (repeatType == null || repeatType.isBlank()) {
			repeatType = "NONE";
			param.setRepeatType(repeatType);
		}
		
		// 2. 반복 간격의 기본값을 설정한다.
		if (param.getRepeatStep() == null) {
			param.setRepeatStep(1);
		}
		
		// 3. 반복 방식별 설정을 검증한다.
		return switch (repeatType) {
		
			case "NONE" -> {
				param.setRepeatUnit(null);
				param.setRepeatStart(null);
				param.setRepeatEnd(null);
				param.setRepeatStep(1);
				param.setRepeatValues(new ArrayList<>());
				yield 1;
			}
			
			case "LIST" -> {
				
				if (!"STATIC".equals(param.getValueType())) {
					throw new IllegalArgumentException("목록 반복은 STATIC 값 유형에서만 사용할 수 있습니다.");
				}
				
				// 파라미터 위치 검증
				if (!"QUERY".equals(param.getParamLocation()) && !"BODY".equals(param.getParamLocation())) {
					throw new IllegalArgumentException("반복 파라미터 위치는 QUERY 또는 BODY여야 합니다.");
				}
				
				if (param.getRepeatValues() == null || param.getRepeatValues().isEmpty()) {
					throw new IllegalArgumentException("반복 목록에 값을 하나 이상 등록해주세요.");
				}
				
				if (param.getRepeatValues().size() > maxTotalRequestCount) {
					throw new IllegalArgumentException("반복 목록은 최대 " + maxTotalRequestCount + "개까지 등록할 수 있습니다.");
				}
				
				Set<String> values = new HashSet<>();
				
				for (int i = 0; i < param.getRepeatValues().size(); i++) {
					
					ExternalApiParamRepeatValueDto repeatValue = param.getRepeatValues().get(i);
					
					if (repeatValue == null || repeatValue.getParamValue() == null
							|| repeatValue.getParamValue().isBlank()) {
						throw new IllegalArgumentException("반복 목록에 빈 값이 있습니다.");
					}
					
					String value = repeatValue.getParamValue().trim();
					
					if (value.length() > 2000) {
						throw new IllegalArgumentException("반복 목록 값은 최대 2000자까지 입력할 수 있습니다.");
					}
					
					if (!values.add(value)) {
						throw new IllegalArgumentException("반복 목록에 중복된 값이 있습니다. value: " + value);
					}
					
					repeatValue.setParamValue(value);
					repeatValue.setSortOrder(i + 1);
				}
				
				param.setRepeatUnit(null);
				param.setRepeatStart(null);
				param.setRepeatEnd(null);
				param.setRepeatStep(1);
				yield param.getRepeatValues().size();
			}
			
			case "RANGE" -> {
				
				if (!"CURRENT_DATE".equals(param.getValueType())) {
					throw new IllegalArgumentException("기간 반복은 CURRENT_DATE 값 유형에서만 사용할 수 있습니다.");
				}
				
				// 파라미터 위치 검증
				if (!"QUERY".equals(param.getParamLocation()) && !"BODY".equals(param.getParamLocation())) {
					throw new IllegalArgumentException("반복 파라미터 위치는 QUERY 또는 BODY여야 합니다.");
				}
				
				// 반복 단위 검증
				if (!"DAY".equals(param.getRepeatUnit())
						&& !"MONTH".equals(param.getRepeatUnit())
						&& !"YEAR".equals(param.getRepeatUnit())) {
					throw new IllegalArgumentException("기간 반복 단위는 DAY, MONTH, YEAR 중 하나여야 합니다.");
				}
				
				if (param.getRepeatStart() == null || param.getRepeatEnd() == null) {
					throw new IllegalArgumentException("기간 반복의 시작값과 종료값을 입력해주세요.");
				}
				
				// 시작, 종료 범위 검증
				if (param.getRepeatStart() < -10000 || param.getRepeatStart() > 10000
						|| param.getRepeatEnd() < -10000 || param.getRepeatEnd() > 10000
						|| param.getRepeatStart() > param.getRepeatEnd()) {
					throw new IllegalArgumentException("기간 반복의 시작값과 종료값이 올바르지 않습니다.");
				}
				
				if (param.getRepeatStep() <= 0) {
					throw new IllegalArgumentException("기간 반복 간격은 1 이상이어야 합니다.");
				}
				
				long count = ((long) param.getRepeatEnd() - param.getRepeatStart())
						/ param.getRepeatStep() + 1;
				
				if (count > maxTotalRequestCount) {
					throw new IllegalArgumentException("기간 반복은 최대 " + maxTotalRequestCount + "개까지 생성할 수 있습니다.");
				}
				
				param.setRepeatValues(new ArrayList<>());
				yield count;
			}
			
			default -> throw new IllegalArgumentException("지원하지 않는 반복 방식입니다. repeatType: " + repeatType);
		};
	}
	
}

package com.kji.scheduler.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.kji.scheduler.dto.AnalysisLoadChainStatusDto;
import com.kji.scheduler.dto.AnalysisLoadColumnValueDto;
import com.kji.scheduler.dto.AnalysisLoadHistoryDto;
import com.kji.scheduler.dto.AnalysisLoadHistorySearchDto;
import com.kji.scheduler.dto.AnalysisLoadListDto;
import com.kji.scheduler.dto.AnalysisLoadRequestParamDto;
import com.kji.scheduler.dto.AnalysisLoadResultSearchDto;
import com.kji.scheduler.dto.AnalysisLoadRetryDto;
import com.kji.scheduler.dto.AnalysisLoadScopeSourceDto;
import com.kji.scheduler.dto.AnalysisLoadScopeTargetDto;
import com.kji.scheduler.dto.AnalysisLoadSearchDto;
import com.kji.scheduler.dto.AnalysisLoadSourceDto;

@Mapper
public interface AnalysisLoadMapper {
	
	/**
	 * 적재 대상 테이블의 기본키 컬럼 목록을 조회한다.
	 *
	 * @param schema 대상 스키마
	 * @param table 대상 테이블
	 * @return 기본키 컬럼 목록
	 */
	List<String> findResultPrimaryKeyColumns(
			@Param("schema") String schema,
			@Param("table") String table);
	
	/**
	 * 적재 대상 테이블에 저장된 전체 데이터 건수를 조회한다.
	 *
	 * @param target 검증된 대상 테이블 식별자
	 * @return 전체 데이터 건수
	 */
	long countAnalysisLoadResults(@Param("target") String target);
	
	/**
	 * 검색조건에 해당하는 적재 결과 목록을 조회한다.
	 *
	 * @param searchDto 검색조건 및 페이징 정보
	 * @param target 검증된 대상 테이블 식별자
	 * @param projection 조회 대상 컬럼
	 * @param sort 기본키 기준 정렬 조건
	 * @return JSON 형태의 적재 결과 목록
	 */
	List<String> findAnalysisLoadResults(
			@Param("searchDto") AnalysisLoadResultSearchDto searchDto,
			@Param("target") String target,
			@Param("projection") String projection,
			@Param("sort") String sort);
	
	/**
	 * 가공 완료 결과를 기반으로 적재 대기 작업을 등록한다.
	 *
	 * @return 등록된 행 수. 결과가 적재 모델 버전과
	 *         일치하지 않으면 0을 반환한다.
	 */
	int insertAnalysisLoadSource(
			@Param("analysisModelVersionId") Long analysisModelVersionId,
			@Param("transformRuleVersionId") Long transformRuleVersionId,
			@Param("transformResultId") Long transformResultId);
	
	int insertAutoLoadSource(@Param("transformResultId") Long transformResultId,
			@Param("analysisModelVersionId") Long analysisModelVersionId);

	Long findAutoLoadSourceId(@Param("transformResultId") Long transformResultId,
			@Param("analysisModelVersionId") Long analysisModelVersionId);
	
	int updateAutoLoadRegistration(
			@Param("transformResultId") Long transformResultId,
			@Param("analysisModelVersionId") Long analysisModelVersionId,
			@Param("status") String status,
			@Param("errorMessage") String errorMessage);

	/**
	 * 적재 모델에 연결된 가공 규칙의 버전 번호를 조회한다.
	 */
	Integer findTransformRuleVersionNo(@Param("transformRuleVersionId") Long transformRuleVersionId);
	
	/**
	 * 선택한 적재 모델 기준으로 가공 결과 및 적재 상태를 조회한다.
	 */
	List<AnalysisLoadListDto> findAnalysisLoadList(
			@Param("searchDto") AnalysisLoadSearchDto searchDto,
			@Param("transformRuleId") Long transformRuleId,
			@Param("analysisModelVersionId") Long analysisModelVersionId,
			@Param("transformRuleVersionId") Long transformRuleVersionId,
			@Param("startAt") LocalDateTime startAt,
			@Param("endAt") LocalDateTime endAt);
	
	/**
	 * 동일한 조건의 가공 결과 전체 건수를 조회한다.
	 */
	long countAnalysisLoadList(
			@Param("searchDto") AnalysisLoadSearchDto searchDto,
			@Param("transformRuleId") Long transformRuleId,
			@Param("analysisModelVersionId") Long analysisModelVersionId,
			@Param("transformRuleVersionId") Long transformRuleVersionId,
			@Param("startAt") LocalDateTime startAt,
			@Param("endAt") LocalDateTime endAt);
	
	/**
	 * 대기 중인 적재 작업을 최대 지정 건수만큼 원자적으로 선점한다.
	 *
	 * @param batchSize 최대 선점 건수
	 * @return 선점한 적재 작업 목록
	 */
	List<AnalysisLoadSourceDto> claimPendingLoads(@Param("batchSize") int batchSize);
	
	/**
	 * 적재 작업 식별자로 실행에 필요한 모델 및 가공 결과 정보를 조회한다.
	 *
	 * @param analysisLoadSourceId 적재 작업 식별자
	 * @return 적재 실행 정보, 없으면 null
	 */
	AnalysisLoadSourceDto findAnalysisLoadSource(@Param("analysisLoadSourceId") Long analysisLoadSourceId);
	
	/**
	 * 변환된 데이터를 적재 대상 업무 테이블에 저장한다.
	 *
	 * @param target 검증 후 따옴표로 감싼 대상 테이블 이름("schema"."table")
	 * @param analysisLoadSourceId 적재 작업 식별자
	 * @param sourceItemNo 가공 결과 배열 항목 순번
	 * @param values DB 컬럼과 변환된 값 목록
	 * @return 저장된 행 수
	 */
	int insertLoadRow(
			@Param("target") String target,
			@Param("analysisLoadSourceId") Long analysisLoadSourceId,
			@Param("sourceItemNo") int sourceItemNo,
			@Param("values") List<AnalysisLoadColumnValueDto> values);
	
	/**
	 * 적재 작업을 성공 상태로 변경하고 실제 적재 건수를 저장한다.
	 *
	 * @param analysisLoadSourceId 적재 작업 식별자
	 * @param loadedCount 적재 완료 건수
	 * @return 변경된 행 수
	 */
	int markLoadSuccess(
			@Param("analysisLoadSourceId") Long analysisLoadSourceId,
			@Param("loadedCount") int loadedCount);
	
	/**
	 * 적재 작업을 실패 상태로 변경하고 오류 메시지를 저장한다.
	 *
	 * @param analysisLoadSourceId 적재 작업 식별자
	 * @param errorMessage 실패 원인
	 * @return 변경된 행 수
	 */
	int markLoadFailed(
			@Param("analysisLoadSourceId") Long analysisLoadSourceId,
			@Param("errorMessage") String errorMessage);
	
	/**
	 * 서버 종료로 RUNNING에 멈춘 적재 작업을 대기 상태로 되돌린다.
	 *
	 * @return 변경된 행 수
	 */
	int resetInterruptedLoads();
	
	/**
	 * 같은 원본의 재적재 요청이 동시에 처리되지 않도록 적재 작업의 Raw Data 행을 잠근다.
	 *
	 * @param analysisLoadSourceId 적재 작업 식별자
	 * @return Raw Data 식별자, 적재 작업이 없으면 null
	 */
	Long lockRawDataForRetry(@Param("analysisLoadSourceId") Long analysisLoadSourceId);
	
	/**
	 * 재적재할 작업과 적재 모델의 현재 버전 정보를 조회한다.
	 */
	AnalysisLoadRetryDto findRetryLoadSource(@Param("analysisLoadSourceId") Long analysisLoadSourceId);
	
	/**
	 * 같은 원본을 이 모델로 이미 적재했거나 적재할 예정인 다른 작업 수를 조회한다.
	 * 현재 모델 버전의 작업은 실패했어도 그 작업에서 재적재해야 하므로 포함한다.
	 */
	long countReloadedSources(
			@Param("analysisLoadSourceId") Long analysisLoadSourceId,
			@Param("analysisModelId") Long analysisModelId,
			@Param("rawDataId") Long rawDataId,
			@Param("currentModelVersionId") Long currentModelVersionId);
	
	/**
	 * 실패한 적재 작업을 대기 상태로 되돌린다.
	 *
	 * @param analysisLoadSourceId 적재 작업 식별자
	 * @return 변경된 행 수
	 */
	int resetFailedLoad(@Param("analysisLoadSourceId") Long analysisLoadSourceId);
	
	/**
	 * 원본 데이터를 받은 API 요청의 파라미터를 조회한다.
	 */
	List<AnalysisLoadRequestParamDto> findRequestParams(@Param("requestId") Long requestId);
	
	/**
	 * 이어서 실행(RESUME)으로 연결된 실행 묶음의 첫 실행 ID를 조회한다.
	 */
	String findExecutionChainRootId(@Param("executionId") String executionId);
	
	/**
	 * 적재 중인 적재 단위에 범위 키와 실행 묶음 ID를 기록한다.
	 */
	int updateLoadScope(
			@Param("analysisLoadSourceId") Long analysisLoadSourceId,
			@Param("scopeKey") String scopeKey,
			@Param("scopeHash") String scopeHash,
			@Param("scopeChainId") String scopeChainId);
	
	/**
	 * 이전 적재분 정리가 필요한 모델과 범위 키를 모델과 범위 해시 순서로 조회한다.
	 * 마지막으로 본 모델과 범위 해시를 넘기면 그 다음 범위부터 조회한다.
	 */
	List<AnalysisLoadScopeTargetDto> findScopeCleanupTargets(
			@Param("afterModelId") Long afterModelId,
			@Param("afterScopeHash") String afterScopeHash,
			@Param("limit") int limit);
	
	/**
	 * 정리할 범위의 적재 단위를 잠근다.
	 */
	List<Long> lockScopeLoadSources(
			@Param("analysisModelId") Long analysisModelId,
			@Param("scopeHash") String scopeHash);
	
	/**
	 * 범위의 교체 전 적재 단위와 실행 묶음 정보를 조회한다.
	 */
	List<AnalysisLoadScopeSourceDto> findScopeLoadSources(
			@Param("analysisModelId") Long analysisModelId,
			@Param("scopeHash") String scopeHash);
	
	/**
	 * 실행 묶음의 성공 실행 수, 받은 원본 수, 이 모델로 적재한 원본 수를 조회한다.
	 */
	AnalysisLoadChainStatusDto findChainLoadStatus(
			@Param("analysisModelId") Long analysisModelId,
			@Param("scopeChainId") String scopeChainId);
	
	/**
	 * 같은 원본을 이 모델로 먼저 적재한 적재 단위를 잠그고 조회한다.
	 */
	List<Long> findPreviousLoadsOfRawData(
			@Param("analysisModelId") Long analysisModelId,
			@Param("rawDataId") Long rawDataId,
			@Param("analysisLoadSourceId") Long analysisLoadSourceId);
	
	/**
	 * 적재 단위로 적재된 업무 테이블 행을 삭제한다.
	 *
	 * @param target 검증 후 따옴표로 감싼 대상 테이블 이름("schema"."table")
	 * @param analysisLoadSourceId 적재 작업 식별자
	 * @return 삭제된 행 수
	 */
	int deleteLoadRowsByLoadSource(
			@Param("target") String target,
			@Param("analysisLoadSourceId") Long analysisLoadSourceId);
	
	/**
	 * 적재 단위를 교체됨으로 표시한다.
	 */
	int markLoadReplaced(
			@Param("analysisLoadSourceId") Long analysisLoadSourceId,
			@Param("replacedByLoadSourceId") Long replacedByLoadSourceId);
	
	/**
	 * 검색 조건과 페이징 정보로 적재 실행 이력을 조회한다.
	 *
	 * @param searchDto 적재 실행 이력 검색 조건과 페이징 정보
	 * @return 적재 작업별 실행 이력 목록
	 */
	List<AnalysisLoadHistoryDto> findAnalysisLoadHistory(AnalysisLoadHistorySearchDto searchDto);
	
	/**
	 * 검색 조건에 맞는 적재 실행 이력의 전체 건수를 조회한다.
	 *
	 * @param searchDto 적재 실행 이력 검색 조건
	 * @return 검색 조건에 맞는 전체 적재 실행 이력 건수
	 */
	long countAnalysisLoadHistory(AnalysisLoadHistorySearchDto searchDto);
	
}

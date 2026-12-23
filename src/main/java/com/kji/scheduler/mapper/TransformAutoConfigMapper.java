
package com.kji.scheduler.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.kji.scheduler.dto.LinkedExternalApiDto;
import com.kji.scheduler.dto.TransformAutoConfigDto;

@Mapper
public interface TransformAutoConfigMapper {
	
	/**
	 * External API에 연결된 자동 가공 규칙 목록을 조회한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return 자동 가공 규칙 연결 목록
	 */
	List<TransformAutoConfigDto> findTransformAutoConfigList(@Param("externalApiId") Long externalApiId);
	
	/**
	 * 가공 규칙에 연결된 External API 목록을 조회한다.
	 * 연결 설정과 External API가 모두 사용 중인 것만 조회한다.
	 *
	 * @param transformRuleId 가공 규칙 식별자
	 * @return 연결된 External API 목록
	 */
	List<LinkedExternalApiDto> findLinkedExternalApiList(@Param("transformRuleId") Long transformRuleId);
	
	/**
	 * External API에 연결된 자동 가공 규칙을 모두 삭제한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return 삭제된 행 수
	 */
	int deleteTransformAutoConfigs(@Param("externalApiId") Long externalApiId);
	
	/**
	 * External API 자동 가공 규칙 연결을 등록한다.
	 *
	 * @param config 자동 가공 규칙 연결 정보
	 * @return 등록된 행 수
	 */
	int insertTransformAutoConfig(TransformAutoConfigDto config);
	
	/**
	 * External API의 활성 자동 가공 규칙과 현재 버전 목록을 조회한다.
	 *
	 * @param externalApiId External API 식별자
	 * @return 활성 자동 가공 규칙의 현재 버전 목록
	 */
	List<TransformAutoConfigDto> findEnabledAutoTransformRules(@Param("externalApiId") Long externalApiId);

	/**
	 * 원본의 API 설정에서 확정된 가공 규칙 버전과 연결된 현재 적재 모델 버전을 조회한다.
	 *
	 * @param rawDataId 수집 원본 데이터 식별자
	 * @param transformRuleVersionId 등록 요청에 확정된 가공 규칙 버전 식별자
	 * @return 일치하는 적재 모델 버전 식별자. 자동 적재 대상이 아니면 null
	 */
	Long findEnabledAutoLoadModelVersionId(@Param("rawDataId") Long rawDataId,
			@Param("transformRuleVersionId") Long transformRuleVersionId);
	
}

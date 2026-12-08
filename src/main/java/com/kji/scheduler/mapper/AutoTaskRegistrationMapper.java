package com.kji.scheduler.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.kji.scheduler.dto.AutoTaskRegistrationDto;

@Mapper
public interface AutoTaskRegistrationMapper {
	
	/**
	 * 자동 가공 또는 적재 등록 요청을 저장한다.
	 *
	 * @param registration 유형과 대상 식별자를 담은 등록 요청
	 * @return 저장된 행 수. 같은 요청이 있으면 0
	 */
	int insertAutoTaskRegistration(AutoTaskRegistrationDto registration);
	
	/**
	 * 유형별로 등록을 시도할 수 있는 대기 요청의 식별자를 조회한다.
	 *
	 * @param registrationType 자동 등록 요청 유형
	 * @param dueAt 등록 가능 여부를 확인할 기준 시각
	 * @param batchSize 최대 조회 건수
	 * @return 대기 요청 식별자 목록
	 */
	List<Long> findPendingAutoTaskRegistrationIds(@Param("registrationType") String registrationType,
			@Param("dueAt") LocalDateTime dueAt, @Param("batchSize") int batchSize);
	
	/**
	 * 실제 작업 생성과 등록 완료에 사용하는 트랜잭션 안에서 대기 요청을 잠근다.
	 *
	 * @param registrationId 잠글 등록 요청 식별자
	 * @param dueAt 등록 가능 여부를 확인할 기준 시각
	 * @return 잠근 요청. 처리할 수 없거나 이미 잠겨 있으면 null
	 */
	AutoTaskRegistrationDto lockPendingAutoTaskRegistration(@Param("registrationId") Long registrationId,
			@Param("dueAt") LocalDateTime dueAt);
	
	/**
	 * 생성했거나 확인한 작업을 등록 요청과 연결하고 완료 상태로 변경한다.
	 *
	 * @param registration 등록 요청 식별자와 실제 작업 식별자를 담은 정보
	 * @param alreadyRegistered 같은 작업이 이미 등록되어 있었는지 여부
	 * @return 수정된 행 수
	 */
	int updateAutoTaskRegistrationComplete(@Param("registration") AutoTaskRegistrationDto registration,
			@Param("alreadyRegistered") boolean alreadyRegistered);
	
	/**
	 * 작업 생성 트랜잭션이 롤백된 후 등록 실패 정보를 갱신한다.
	 *
	 * @param registration 등록 요청 식별자, 시도 전 횟수, 다음 시도 시각과 실패 사유를 담은 정보
	 * @return 수정된 행 수. 상태 또는 시도 횟수가 변경됐으면 0
	 */
	int updateAutoTaskRegistrationFailure(AutoTaskRegistrationDto registration);
	
}

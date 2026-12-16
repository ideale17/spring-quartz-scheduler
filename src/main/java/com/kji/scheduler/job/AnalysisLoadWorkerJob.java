
package com.kji.scheduler.job;

import java.util.List;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.quartz.QuartzJobBean;

import com.kji.scheduler.dto.AnalysisLoadScopeTargetDto;
import com.kji.scheduler.service.AnalysisLoadScopeService;
import com.kji.scheduler.service.AnalysisLoadWorkerService;
import com.kji.scheduler.service.AutoTaskRegistrationWorkerService;

/**
 * Quartz 실행 주기마다 대기 중인 데이터 적재 작업을 일괄 처리한다.
 */
@DisallowConcurrentExecution
public class AnalysisLoadWorkerJob extends QuartzJobBean {
	
	private static final Logger log = LoggerFactory.getLogger(AnalysisLoadWorkerJob.class);
	private static final String BATCH_SIZE_PARAM = "BATCH_SIZE";
	private static final int DEFAULT_BATCH_SIZE = 100;
	private static final String INVALID_BATCH_SIZE_MESSAGE = "BATCH_SIZE는 1~100 사이의 정수여야 합니다.";
	
	private final AnalysisLoadWorkerService analysisLoadWorkerService;
	private final AutoTaskRegistrationWorkerService autoTaskRegistrationWorkerService;
	private final AnalysisLoadScopeService analysisLoadScopeService;
	
	public AnalysisLoadWorkerJob(AnalysisLoadWorkerService analysisLoadWorkerService,
			AutoTaskRegistrationWorkerService autoTaskRegistrationWorkerService,
			AnalysisLoadScopeService analysisLoadScopeService) {
		this.analysisLoadWorkerService = analysisLoadWorkerService;
		this.autoTaskRegistrationWorkerService = autoTaskRegistrationWorkerService;
		this.analysisLoadScopeService = analysisLoadScopeService;
	}
	
	/**
	 * 대기 중인 적재 작업을 지정된 최대 건수만큼 처리한다.
	 *
	 * @param context Quartz 실행 컨텍스트
	 * @throws JobExecutionException Worker 실행 자체에 실패한 경우
	 */
	@Override
	protected void executeInternal(JobExecutionContext context) throws JobExecutionException {
		
		// 1. 실행 파라미터를 검증한 후 배치 크기를 확정한다.
		int batchSize;
		
		try {
			batchSize = resolveBatchSize(context.getMergedJobDataMap());
		} catch (IllegalArgumentException e) {
			throw new JobExecutionException(e.getMessage(), e);
		}
		
		// 2. 가공 성공 후 저장된 자동 적재 등록 요청을 먼저 처리한다.
		try {
			autoTaskRegistrationWorkerService.registerPendingLoadTasks(batchSize);
		} catch (Exception e) {
			log.error("자동 적재 등록 대기 목록 조회 실패. fireInstanceId: {}", context.getFireInstanceId(), e);
		}
		
		try {
			// 3. 대기 중인 적재 작업을 지정한 건수만큼 선점하여 처리한다.
			int processedCount = analysisLoadWorkerService.processBatch(batchSize);
			
			// 4. 설정한 배치 크기와 실제 선점 건수를 기록한다.
			log.info("데이터 적재 Worker 실행 완료. fireInstanceId: {}, 배치 크기: {}, 선점 건수: {}",
					context.getFireInstanceId(), batchSize, processedCount);
			
		} catch (Exception e) {
			// 5. Worker 실행 자체가 실패하면 Quartz에 예외를 전달한다.
			throw new JobExecutionException("데이터 적재 Worker 실행 중 오류가 발생했습니다.", e);
		}
		
		// 6. 범위 교체 모델에서 같은 범위를 다시 적재한 경우 이전 적재분을 배치 크기만큼 정리한다.
		cleanupReplacedScopes(context, batchSize);
		
	}
	
	/**
	 * 범위 교체 대상마다 별도 트랜잭션으로 이전 적재분을 정리한다.
	 * 한 범위의 정리 실패는 기록만 하고 다음 범위를 계속 처리한다.
	 *
	 * @param context Quartz 실행 컨텍스트
	 * @param batchSize 한 번에 정리할 최대 범위 수
	 */
	private void cleanupReplacedScopes(JobExecutionContext context, int batchSize) {
		
		List<AnalysisLoadScopeTargetDto> targets;
		
		try {
			targets = analysisLoadScopeService.findCleanupTargets(batchSize);
		} catch (Exception e) {
			log.error("범위 정리 대상 조회 실패. fireInstanceId: {}", context.getFireInstanceId(), e);
			return;
		}
		
		int replacedCount = 0;
		
		for (AnalysisLoadScopeTargetDto target : targets) {
			try {
				replacedCount += analysisLoadScopeService.cleanupScope(target.getAnalysisModelId(), target.getScopeHash());
			} catch (Exception e) {
				log.error("범위 정리 실패. analysisModelId: {}, scopeKey: {}",
						target.getAnalysisModelId(), target.getScopeKey(), e);
			}
		}
		
		if (!targets.isEmpty()) {
			log.info("범위 정리 완료. fireInstanceId: {}, 대상 범위: {}, 교체 적재 단위: {}",
					context.getFireInstanceId(), targets.size(), replacedCount);
		}
	}
	
	// Job 저장과 실행에 동일한 배치 크기 규칙을 적용한다.
	public static int resolveBatchSize(JobDataMap dataMap) {
		
		if (!dataMap.containsKey(BATCH_SIZE_PARAM)) return DEFAULT_BATCH_SIZE;
		
		int batchSize;
		
		try {
			batchSize = Integer.parseInt(String.valueOf(dataMap.get(BATCH_SIZE_PARAM)).trim());
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException(INVALID_BATCH_SIZE_MESSAGE);
		}
		
		if (batchSize < 1 || batchSize > 100) {
			throw new IllegalArgumentException(INVALID_BATCH_SIZE_MESSAGE);
		}
		
		return batchSize;
	}
	
}

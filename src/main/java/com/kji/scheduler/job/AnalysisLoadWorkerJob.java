
package com.kji.scheduler.job;

import java.util.List;

import org.quartz.DisallowConcurrentExecution;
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
	private static final int BATCH_SIZE = 100;
	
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
		
		// 1. 가공 성공 후 저장된 자동 적재 등록 요청을 먼저 처리한다.
		try {
			autoTaskRegistrationWorkerService.registerPendingLoadTasks(BATCH_SIZE);
		} catch (Exception e) {
			log.error("자동 적재 등록 대기 목록 조회 실패. fireInstanceId: {}", context.getFireInstanceId(), e);
		}
		
		try {
			// 2. 대기 중인 적재 작업을 지정한 건수만큼 선점하여 처리한다.
			int processedCount = analysisLoadWorkerService.processBatch(BATCH_SIZE);
			
			// 3. 이번 Quartz 실행에서 선점한 적재 작업 건수를 기록한다.
			log.info("데이터 적재 Worker 실행 완료. fireInstanceId: {}, 선점 건수: {}",
					context.getFireInstanceId(), processedCount);
			
		} catch (Exception e) {
			// 4. Worker 실행 자체가 실패하면 Quartz에 예외를 전달한다.
			throw new JobExecutionException("데이터 적재 Worker 실행 중 오류가 발생했습니다.", e);
		}
		
		// 5. 범위 교체 모델에서 같은 범위를 다시 적재한 경우 이전 적재분을 정리한다.
		cleanupReplacedScopes(context);
		
	}
	
	/**
	 * 범위 교체 대상마다 별도 트랜잭션으로 이전 적재분을 정리한다.
	 * 한 범위의 정리 실패는 기록만 하고 다음 범위를 계속 처리한다.
	 *
	 * @param context Quartz 실행 컨텍스트
	 */
	private void cleanupReplacedScopes(JobExecutionContext context) {
		
		List<AnalysisLoadScopeTargetDto> targets;
		
		try {
			targets = analysisLoadScopeService.findCleanupTargets(BATCH_SIZE);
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
	
}

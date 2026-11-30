
package com.kji.scheduler.job;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.quartz.QuartzJobBean;

import com.kji.scheduler.service.AnalysisLoadWorkerService;
import com.kji.scheduler.service.AutoAnalysisLoadRegistrationService;

/**
 * Quartz 실행 주기마다 대기 중인 데이터 적재 작업을 일괄 처리한다.
 */
@DisallowConcurrentExecution
public class AnalysisLoadWorkerJob extends QuartzJobBean {
	
	private static final Logger log = LoggerFactory.getLogger(AnalysisLoadWorkerJob.class);
	private static final int BATCH_SIZE = 100;
	
	private final AnalysisLoadWorkerService analysisLoadWorkerService;
	private final AutoAnalysisLoadRegistrationService autoAnalysisLoadRegistrationService;
	
	public AnalysisLoadWorkerJob(AnalysisLoadWorkerService analysisLoadWorkerService,
			AutoAnalysisLoadRegistrationService autoAnalysisLoadRegistrationService) {
		this.analysisLoadWorkerService = analysisLoadWorkerService;
		this.autoAnalysisLoadRegistrationService = autoAnalysisLoadRegistrationService;
	}
	
	/**
	 * 대기 중인 적재 작업을 지정된 최대 건수만큼 처리한다.
	 *
	 * @param context Quartz 실행 컨텍스트
	 * @throws JobExecutionException Worker 실행 자체에 실패한 경우
	 */
	@Override
	protected void executeInternal(JobExecutionContext context) throws JobExecutionException {
		// 1. 이전 가공 실행에서 남긴 자동 적재 등록 대기를 처리한다.
		try {
			autoAnalysisLoadRegistrationService.registerPendingLoads(BATCH_SIZE);
		} catch (Exception e) {
			log.error("자동 적재 등록 대기 목록 조회 실패. fireInstanceId: {}", context.getFireInstanceId(), e);
		}
		
		try {
			// 2. 대기 중인 적재 작업을 최대 50건 선점하여 처리한다.
			int processedCount = analysisLoadWorkerService.processBatch(BATCH_SIZE);
			
			// 3. 이번 Quartz 실행에서 선점한 적재 작업 건수를 기록한다.
			log.info("데이터 적재 Worker 실행 완료. fireInstanceId: {}, 선점 건수: {}",
					context.getFireInstanceId(), processedCount);
			
		} catch (Exception e) {
			// 4. Worker 실행 자체가 실패하면 Quartz에 예외를 전달한다.
			throw new JobExecutionException("데이터 적재 Worker 실행 중 오류가 발생했습니다.", e);
		}
		
	}
	
}

package com.kji.scheduler.service;

import java.util.function.IntSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Service;

import com.kji.scheduler.mapper.AnalysisLoadMapper;
import com.kji.scheduler.mapper.ExternalApiExecutionLogMapper;
import com.kji.scheduler.mapper.TransformTaskMapper;

/**
 * 서버가 작업 중 종료되어 RUNNING에 멈춘 수집, 가공, 적재를 서버 시작 시 정리한다.
 *
 * Quartz와 웹 서버보다 먼저 실행되므로 이 시점의 RUNNING은 모두 이전 서버가 남긴 작업이다.
 * 같은 DB를 사용하는 서버가 한 대라는 전제로 동작한다.
 */
@Service
public class InterruptedTaskRecoveryService implements SmartLifecycle {
	
	private static final Logger log = LoggerFactory.getLogger(InterruptedTaskRecoveryService.class);
	private static final String INTERRUPTED_MESSAGE = "서버 종료로 실행이 중단되었습니다.";
	
	private final ExternalApiExecutionLogMapper executionLogMapper;
	private final TransformTaskMapper transformTaskMapper;
	private final AnalysisLoadMapper analysisLoadMapper;
	
	private volatile boolean running;
	
	public InterruptedTaskRecoveryService(
			ExternalApiExecutionLogMapper executionLogMapper,
			TransformTaskMapper transformTaskMapper,
			AnalysisLoadMapper analysisLoadMapper) {
		this.executionLogMapper = executionLogMapper;
		this.transformTaskMapper = transformTaskMapper;
		this.analysisLoadMapper = analysisLoadMapper;
	}
	
	/**
	 * 멈춘 작업을 정리한다. 수집은 사람이 이어서 실행할 수 있도록 실패로, 가공과 적재는 Worker가 다시 처리하도록 대기로 바꾼다.
	 */
	@Override
	public void start() {
		
		// 1. 수집 실행을 실패로 종료한다.
		recover("수집", () -> executionLogMapper.markInterruptedExecutionsFailed(INTERRUPTED_MESSAGE));
		
		// 2. 가공 작업을 대기로 되돌린다.
		recover("가공", transformTaskMapper::resetInterruptedTasks);
		
		// 3. 적재 작업을 대기로 되돌린다.
		recover("적재", analysisLoadMapper::resetInterruptedLoads);
		
		running = true;
	}
	
	/**
	 * 한 단계의 멈춘 작업을 정리하고 건수를 기록한다. 실패해도 나머지 단계와 서버 시작은 계속한다.
	 *
	 * @param step 로그에 남길 단계 이름
	 * @param recovery 멈춘 작업을 정리하고 변경된 행 수를 반환하는 처리
	 */
	private void recover(String step, IntSupplier recovery) {
		
		try {
			int count = recovery.getAsInt();
			
			if (count > 0) {
				log.warn("서버 종료로 멈춘 {} 작업을 정리했습니다. 건수: {}", step, count);
			}
		} catch (Exception e) {
			log.error("서버 종료로 멈춘 {} 작업을 정리하지 못했습니다.", step, e);
		}
	}
	
	@Override
	public void stop() {
		running = false;
	}
	
	@Override
	public boolean isRunning() {
		return running;
	}
	
	/**
	 * 값이 작을수록 먼저 시작한다. Quartz와 웹 서버는 Integer.MAX_VALUE에 가까운 값을 사용한다.
	 */
	@Override
	public int getPhase() {
		return 0;
	}
	
}

package com.kji.scheduler.config;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.CustomizableThreadFactory;

/**
 * 화면에서 요청한 External API 실행을 백그라운드에서 처리할 스레드풀을 설정한다.
 */
@Configuration
public class ExternalApiExecutorConfig {
	
	public static final String MANUAL_EXECUTOR = "externalApiManualExecutor";
	
	/**
	 * 즉시 실행, 이어서 실행, 처음부터 재실행 전용 스레드풀을 생성한다.
	 *
	 * 대기열을 두지 않아 스레드가 모두 사용 중이면 요청을 거절한다. 대기열을 두면 시작하지 않은 실행도 RUNNING으로 보인다.
	 * 서버 종료 시 실행이 끝나기를 기다리지 않는다. 멈춘 실행은 다음 서버 시작 시 실패로 정리한다.
	 *
	 * @param threadCount 동시에 처리할 최대 실행 수
	 * @return 수동 실행 전용 스레드풀
	 */
	@Bean(name = MANUAL_EXECUTOR, destroyMethod = "shutdownNow", defaultCandidate = false)
	public ExecutorService externalApiManualExecutor(@Value("${external-api.manual-execution-threads}") int threadCount) {
		return new ThreadPoolExecutor(
				0,
				threadCount,
				60L,
				TimeUnit.SECONDS,
				new SynchronousQueue<>(),
				new CustomizableThreadFactory("external-api-manual-")
		);
	}
	
}

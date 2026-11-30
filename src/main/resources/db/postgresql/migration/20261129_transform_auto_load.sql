-- 자동 적재 연결 및 가공 작업별 적재 모델 버전 확정
BEGIN;

ALTER TABLE sched_transform_auto_config
    ADD COLUMN analysis_model_id BIGINT,
    ADD CONSTRAINT fk_transform_auto_config_model
        FOREIGN KEY (analysis_model_id) REFERENCES sched_analysis_model (analysis_model_id);

COMMENT ON COLUMN sched_transform_auto_config.analysis_model_id
IS '자동 적재 모델 식별자. 이 API의 가공 규칙에 연결한 적재 모델(NULL: 자동 적재 미설정)';

ALTER TABLE sched_transform_task
    ADD COLUMN analysis_model_version_id BIGINT,
    ADD COLUMN auto_load_status VARCHAR(20),
    ADD COLUMN auto_load_error_message VARCHAR(2000),
    ADD CONSTRAINT fk_transform_task_load_model_version
        FOREIGN KEY (analysis_model_version_id) REFERENCES sched_analysis_model_version (analysis_model_version_id),
    ADD CONSTRAINT ck_transform_task_auto_load_status
        CHECK (auto_load_status IS NULL OR (
            analysis_model_version_id IS NOT NULL AND status = 'SUCCESS'
            AND auto_load_status IN ('PENDING', 'REGISTERED', 'ALREADY_REGISTERED', 'FAILED')
        ));

CREATE INDEX idx_transform_task_auto_load_pending
    ON sched_transform_task (transform_task_id)
    WHERE auto_load_status = 'PENDING';

COMMENT ON COLUMN sched_transform_task.analysis_model_version_id
IS '자동 적재 모델 버전 식별자. 가공 작업 등록 시 확정한 적재 모델 버전(NULL: 자동 적재 대상 아님)';

COMMENT ON COLUMN sched_transform_task.auto_load_status
IS '자동 적재 작업 등록 상태(PENDING: 등록 대기, REGISTERED: 등록 완료, ALREADY_REGISTERED: 동일 모델 버전과 Raw Data의 작업이 이미 등록됨, FAILED: 등록 실패). 실제 적재 처리 상태는 sched_analysis_load_source.status에서 관리한다.';

COMMENT ON COLUMN sched_transform_task.auto_load_error_message
IS '자동 적재 작업 등록 실패 시 오류 메시지. 실제 적재 처리 오류는 sched_analysis_load_source.error_message에서 관리한다.';

COMMIT;

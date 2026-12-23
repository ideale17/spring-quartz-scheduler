-- 같은 External API 실행을 한 번만 재처리하도록 재처리 원본 인덱스를 UNIQUE로 교체한다.
-- 데이터는 변경하지 않는다. 이미 두 번 이상 재처리한 실행이 있으면 실패하고 기존 인덱스가 유지된다.
--
-- 실행 전 확인(0건이어야 한다):
-- SELECT source_execution_id, COUNT(*)
--   FROM sched_external_api_exec_log
--  WHERE source_execution_id IS NOT NULL
--  GROUP BY source_execution_id
-- HAVING COUNT(*) > 1;

BEGIN;

CREATE UNIQUE INDEX uq_external_api_exec_source
    ON sched_external_api_exec_log (source_execution_id)
    WHERE source_execution_id IS NOT NULL;

DROP INDEX idx_external_api_exec_source;

COMMIT;

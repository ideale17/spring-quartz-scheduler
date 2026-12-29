-- 같은 External API를 동시에 두 번 실행하지 못하도록 실행 중인 이력에 UNIQUE 인덱스를 추가한다.
-- 데이터는 변경하지 않는다. 같은 API의 RUNNING 이력이 두 건 이상 있으면 실패한다.
-- 백엔드를 배포하기 전에 실행한다.
--
-- 실행 전 확인(0건이어야 한다):
-- SELECT external_api_id, COUNT(*)
--   FROM sched_external_api_exec_log
--  WHERE status = 'RUNNING'
--  GROUP BY external_api_id
-- HAVING COUNT(*) > 1;

CREATE UNIQUE INDEX uq_external_api_exec_running
    ON sched_external_api_exec_log (external_api_id)
    WHERE status = 'RUNNING';

-- 기존 가공 작업에 저장된 자동 적재 등록 이력을 신규 요청으로 이관한다.
BEGIN;

INSERT INTO sched_auto_task_registration (
    registration_type,
    transform_result_id,
    analysis_model_version_id,
    status,
    analysis_load_source_id,
    attempt_count,
    error_message,
    created_at,
    updated_at
)
SELECT 'LOAD',
       R.transform_result_id,
       T.analysis_model_version_id,
       T.auto_load_status,
       CASE WHEN T.auto_load_status IN ('REGISTERED', 'ALREADY_REGISTERED')
            THEN L.analysis_load_source_id END,
       CASE WHEN T.auto_load_status = 'PENDING' THEN 0 ELSE 1 END,
       T.auto_load_error_message,
       COALESCE(T.finished_at, T.created_at),
       T.updated_at
  FROM sched_transform_task T
  LEFT JOIN sched_transform_result R
    ON R.transform_task_id = T.transform_task_id
  LEFT JOIN sched_analysis_load_source L
    ON L.analysis_model_version_id = T.analysis_model_version_id
   AND L.raw_data_id = T.raw_data_id
 WHERE T.status = 'SUCCESS'
   AND T.auto_load_status IS NOT NULL
   AND NOT EXISTS (
       SELECT 1
         FROM sched_auto_task_registration A
        WHERE A.registration_type = 'LOAD'
          AND A.transform_result_id = R.transform_result_id
          AND A.analysis_model_version_id = T.analysis_model_version_id
   )
ON CONFLICT DO NOTHING;

COMMIT;

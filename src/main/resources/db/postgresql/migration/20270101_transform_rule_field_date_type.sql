-- 가공 규칙 추출 필드의 데이터 타입에 DATE를 추가한다.
-- 허용 값만 늘리며 저장된 규칙은 변경하지 않는다.
-- 백엔드를 배포하기 전에 실행한다.

BEGIN;

ALTER TABLE sched_transform_rule_field
    DROP CONSTRAINT ck_transform_rule_field_type,
    ADD CONSTRAINT ck_transform_rule_field_type
        CHECK (
            data_type IN (
                'STRING',
                'INTEGER',
                'DECIMAL',
                'BOOLEAN',
                'DATETIME',
                'DATE'
            )
        );

COMMENT ON COLUMN sched_transform_rule_field.data_type
IS '출력 데이터 타입(STRING, INTEGER, DECIMAL, BOOLEAN, DATETIME, DATE)';

COMMIT;

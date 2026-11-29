-- 집수리 만료·사진 정리를 API 주기 실행에서 독립 일일 Batch로 이전한다.
-- 시간대는 기존 BatchTriggerScheduler와 동일한 애플리케이션 Clock(Asia/Seoul)을 따른다.
-- Hibernate가 과거에 생성했을 수 있는 enum check도 새 키를 허용하도록 갱신한다.
ALTER TABLE batch_schedules DROP CONSTRAINT IF EXISTS batch_schedules_schedule_key_check;
ALTER TABLE batch_schedules ADD CONSTRAINT batch_schedules_schedule_key_check
    CHECK (schedule_key IN (
        'DAILY_NOTIFICATION', 'DAILY_NOTIFICATION_RETRY',
        'DUE_ALIMTALK', 'DUE_ALIMTALK_RETRY', 'DAILY_DISPATCH_AUDIT',
        'SILENT_WAKEUP', 'REFRESH_TOKEN_HISTORY_CLEANUP',
        'MAINTENANCE_REQUEST_EXPIRY', 'MAINTENANCE_PHOTO_CLEANUP'
    ));

INSERT INTO batch_schedules (schedule_key, cron_expression, enabled, created_at, updated_at)
VALUES ('MAINTENANCE_REQUEST_EXPIRY', '0 30 3 * * *', true, now(), now()),
       ('MAINTENANCE_PHOTO_CLEANUP', '0 0 4 * * *', true, now(), now())
ON CONFLICT (schedule_key) DO NOTHING;

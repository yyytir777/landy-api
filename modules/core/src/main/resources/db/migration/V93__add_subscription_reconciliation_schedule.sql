-- 구독 재확인은 5분 구간 단위의 멱등 Job이다. 관리자 예약 조회·수정에도 같은 DB 행을 제공한다.
ALTER TABLE batch_schedules DROP CONSTRAINT IF EXISTS batch_schedules_schedule_key_check;
ALTER TABLE batch_schedules ADD CONSTRAINT batch_schedules_schedule_key_check
    CHECK (schedule_key IN (
        'DAILY_NOTIFICATION', 'DAILY_NOTIFICATION_RETRY',
        'DUE_ALIMTALK', 'DUE_ALIMTALK_RETRY', 'DAILY_DISPATCH_AUDIT',
        'SILENT_WAKEUP', 'REFRESH_TOKEN_HISTORY_CLEANUP',
        'MAINTENANCE_REQUEST_EXPIRY', 'MAINTENANCE_PHOTO_CLEANUP',
        'SUBSCRIPTION_RECONCILIATION'
    ));

INSERT INTO batch_schedules (schedule_key, cron_expression, enabled, created_at, updated_at)
VALUES ('SUBSCRIPTION_RECONCILIATION', '30 */5 * * * *', true,
        CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Seoul', CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Seoul')
ON CONFLICT (schedule_key) DO NOTHING;

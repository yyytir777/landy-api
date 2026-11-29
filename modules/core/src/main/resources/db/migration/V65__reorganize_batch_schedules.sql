-- 배치 스케줄 행 정리: 불필요한 재시작 trigger를 지우고 납부일 알림톡 스케줄을 추가한다.

-- 재시작 trigger를 잡마다 최소한으로 줄인다.
--
-- 재시작이 실제로 구하는 상황은 "일시적 인프라 장애"와 "발화 시각에 앱이 떠 있지 않음" 둘뿐이고,
-- 사용자 데이터 오류는 몇 번을 다시 돌려도 같은 자리에서 실패한다. 그래서 날짜가 지나면 의미가 없는
-- 일회성 알림(납부일 리마인더)만 재시작을 남기고 나머지는 없앤다. 부수 효과로 배포 금지 창이
-- 09:00~23:00에서 09:00~09:15로 줄어든다.
--
-- silent wakeup은 서버측 중복 방지가 없는 토픽 푸시라 재시작이 전원 재발송이고,
-- refresh token 정리는 하루를 걸러도 다음 날이 더 많이 지운다.
DELETE FROM batch_schedules
WHERE schedule_key IN (
    'DAILY_NOTIFICATION_RETRY_FINAL',
    'DAILY_NOTIFICATION_LATE_RETRY',
    'SILENT_WAKEUP_RETRY',
    'SILENT_WAKEUP_RETRY_FINAL',
    'REFRESH_TOKEN_CLEANUP_RETRY'
);

-- 남기는 재시작은 09:10 한 번이다. 운영자가 이미 바꿔 둔 값은 덮지 않는다.
UPDATE batch_schedules
SET cron_expression = '0 10 9 * * *',
    updated_at      = now()
WHERE schedule_key = 'DAILY_NOTIFICATION_RETRY'
  AND cron_expression = '0 10/10 9 * * *';

-- ─────────────────────────────────────────────────────────────

-- 이 브랜치가 추가하는 trigger의 스케줄 행이다. 테이블 생성과 의미가 달라 스크립트를 나눈다.
-- 어드민에서 cron을 조회·수정하려면 이 행이 반드시 있어야 한다.
-- AdminBatchService는 batch_schedules 행만 나열하고, 행이 없으면 수정 요청에 404를 낸다.
--
-- DAILY_DISPATCH_AUDIT(10:00)은 그날의 발송 창이 모두 닫힌 뒤 알림과 알림톡에 남은 미해결 건을 한 번 센다.
-- 각 발송 Job은 "이번 실행이 실패시킨 건"만 판정하므로 - 09:00에 실패한 행은 09:10이 다시 시도할 몫이다 -
-- "아직 남은 건이 있는가"는 이 Job만 본다. 읽기만 하므로 재시작 행은 두지 않는다.
INSERT INTO batch_schedules (schedule_key, cron_expression, enabled, created_at, updated_at)
VALUES ('DUE_ALIMTALK', '0 20 8 * * *', true, now(), now()),
       ('DUE_ALIMTALK_RETRY', '0 30 8 * * *', true, now(), now()),
       ('DAILY_DISPATCH_AUDIT', '0 0 10 * * *', true, now(), now())
ON CONFLICT (schedule_key) DO NOTHING;

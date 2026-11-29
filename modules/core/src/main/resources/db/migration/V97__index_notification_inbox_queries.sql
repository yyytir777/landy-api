-- 알림 배지(미읽음 수)와 알림함 목록은 사용자별 조회인데 user_id로 시작하는 인덱스가 없어
-- 알림이 쌓일수록 notifications 전체를 훑었다.
-- 조건은 NotificationRepository의 파생 쿼리와 같아야 부분 인덱스가 선택된다.
-- concurrent build 중단은 같은 이름의 invalid index를 남길 수 있다. Flyway repair 후 재실행이
-- invalid index를 건너뛰지 않도록 먼저 제거한 뒤 다시 생성한다.

-- 미읽음 수는 count(notification_id)라 ID를 INCLUDE해야 테이블을 읽지 않는다.
-- 읽음 처리된 알림은 인덱스에서 빠지므로 크기는 미읽음 알림 수에 비례한다. 전체 읽음 처리 조회도 같은 조건이다.
DROP INDEX CONCURRENTLY IF EXISTS ix_notifications_user_unread;

CREATE INDEX CONCURRENTLY ix_notifications_user_unread
    ON notifications (user_id) INCLUDE (notification_id)
    WHERE is_read = false AND deleted_at IS NULL;

-- 알림함은 최신 ID 순 LIMIT 조회다. 정렬 키를 user_id 바로 뒤에 두어 다른 사용자 행을 버리지 않고 조기 종료한다.
DROP INDEX CONCURRENTLY IF EXISTS ix_notifications_user_inbox;

CREATE INDEX CONCURRENTLY ix_notifications_user_inbox
    ON notifications (user_id, notification_id DESC)
    WHERE deleted_at IS NULL;

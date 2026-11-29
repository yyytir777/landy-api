-- 미납 알림을 프리셋(+1/+2/+3/+5/+7일)에서 완납 전 매일 발송하는 정책으로 확장한다.
-- days_after_due_date가 NULL인 과거/롤링 배포 행은 기존 규칙대로 +1일로 간주한다.

ALTER TABLE notifications
    DROP CONSTRAINT IF EXISTS notifications_days_after_due_date_check;

ALTER TABLE notifications
    ADD CONSTRAINT notifications_days_after_due_date_check
        CHECK (
            (type = 'DUE' AND days_after_due_date IS NOT NULL AND days_after_due_date = 0)
            OR (type = 'OVERDUE' AND (days_after_due_date IS NULL OR days_after_due_date > 0))
            OR (type NOT IN ('DUE', 'OVERDUE') AND days_after_due_date IS NULL)
        );

-- 활성 legacy 설정이 존재하지만 모두 꺼진 사용자는 빈 선택지를 미납 알림 opt-out으로 해석한다.
-- 설정 행 자체가 없는 사용자는 기존 +1일 fallback을 유지해야 하므로 변경하지 않는다.
UPDATE users u
SET notify_overdue = false,
    updated_at = now()
WHERE u.deleted_at IS NULL
  AND EXISTS (
      SELECT 1
      FROM user_overdue_reminder_settings settings
      WHERE settings.user_id = u.user_id
        AND settings.deleted_at IS NULL
  )
  AND NOT EXISTS (
      SELECT 1
      FROM user_overdue_reminder_settings settings
      WHERE settings.user_id = u.user_id
        AND settings.deleted_at IS NULL
        AND settings.enabled = true
  );

-- 생성일 충돌을 명시적으로 검사한다. 충돌 행은 자동 정리하지 않으며 한 건이라도 있으면
-- 예외를 발생시켜 이 마이그레이션 전체를 롤백한다.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM notifications
        WHERE type = 'OVERDUE'
          AND tenant_id IS NOT NULL
        GROUP BY tenant_id, target_date + COALESCE(days_after_due_date, 1)
        HAVING COUNT(*) > 1
    ) THEN
        RAISE EXCEPTION 'OVERDUE daily notification collisions must be resolved before migration';
    END IF;
END
$$;

-- soft delete 여부와 무관하게 임차인별 실제 생성일에는 미납 알림을 한 번만 만든다.
-- V26의 offset 기반 ux_notifications_dedup은 롤링 배포/롤백 호환을 위해 유지한다.
CREATE UNIQUE INDEX ux_notifications_overdue_daily
    ON notifications (
        tenant_id,
        (target_date + COALESCE(days_after_due_date, 1))
    )
    WHERE type = 'OVERDUE';

-- 예약 알림 coordinator가 활성 임차인의 사용자 ID를 오름차순 keyset으로 순회할 때 사용한다.
CREATE INDEX ix_tenants_notification_enabled_user
    ON tenants (user_id)
    WHERE deleted_at IS NULL
      AND notify_enabled = true;

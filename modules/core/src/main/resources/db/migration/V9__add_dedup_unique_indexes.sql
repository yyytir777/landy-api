-- 중복 방지 부분 유니크 인덱스. 앱 레벨 중복 체크(check-then-insert)를 백업하는
-- DB 차원 방어선으로, 다중 인스턴스·잡 재실행 시 경쟁을 차단한다.

-- 스케줄 알림은 (tenant_id, type, target_date)로 유일하다.
-- DUE/OVERDUE만 대상이다. CUSTOM(tenant_id NULL)·PAYMENT_RECORDED(같은 날 여러 건 가능)에는
-- 유일성을 강제하면 안 되므로 type 조건으로 제외한다. soft delete된 과거 알림도 제외한다.
CREATE UNIQUE INDEX IF NOT EXISTS ux_notifications_dedup
    ON notifications (tenant_id, type, target_date)
    WHERE deleted_at IS NULL AND type IN ('DUE', 'OVERDUE');

-- 임차인·청구월당 납부 내역은 유일하다. soft delete된 납부 내역은 제외한다.
CREATE UNIQUE INDEX IF NOT EXISTS ux_payments_tenant_billing_month
    ON payments (tenant_id, billing_month)
    WHERE deleted_at IS NULL;

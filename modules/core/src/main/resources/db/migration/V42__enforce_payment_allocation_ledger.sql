-- 납부 배분 원장화의 contract 단계: 배분을 필수 원장 값으로 강제한다.
-- V41(expand) 배포가 전체 인스턴스에 완료된 뒤 실행한다 — 이 시점에는 배분 없이 INSERT하는
-- 구버전 writer가 없다. expand 롤링 창에서 구버전 인스턴스가 남긴 잔여 NULL 행을 V41과 같은
-- 규칙으로 재백필(idempotent)한 뒤, NOT NULL과 합계 필수 CHECK로 전환한다.

CREATE TEMP TABLE payment_allocation_backfill ON COMMIT DROP AS
WITH candidates AS (
    SELECT p.payment_id,
           p.amount,
           p.billing_month,
           t.tenant_id AS resolved_tenant_id,
           t.start_date,
           t.end_date,
           policy.tenant_billing_policy_id,
           policy.maintenance_fee,
           policy.payment_day,
           policy.rent_billing_cycle
    FROM payments p
    LEFT JOIN tenants t ON t.tenant_id = p.tenant_id
    LEFT JOIN LATERAL (
        SELECT candidate_policy.*
        FROM tenant_billing_policies candidate_policy
        WHERE candidate_policy.tenant_id = p.tenant_id
          AND candidate_policy.effective_from_month <= p.billing_month
        -- 활성 정책을 우선한다. 회원 탈퇴로 전 이력이 soft delete된 행만 삭제 정책을 fallback으로 사용한다.
        ORDER BY (candidate_policy.deleted_at IS NULL) DESC,
                 candidate_policy.effective_from_month DESC,
                 candidate_policy.tenant_billing_policy_id DESC
        LIMIT 1
    ) policy ON TRUE
    WHERE p.rent_amount IS NULL
      AND p.maintenance_amount IS NULL
), billing_dates AS (
    SELECT candidates.*,
           billing_month
               + (LEAST(
                      payment_day,
                      EXTRACT(DAY FROM billing_month + INTERVAL '1 month - 1 day')::INTEGER
                  ) - 1) AS billing_reference_date,
           ((EXTRACT(YEAR FROM billing_month)::INTEGER - EXTRACT(YEAR FROM start_date)::INTEGER) * 12
               + EXTRACT(MONTH FROM billing_month)::INTEGER
               - EXTRACT(MONTH FROM start_date)::INTEGER) AS months_from_anchor
    FROM candidates
), period_starts AS (
    SELECT billing_dates.*,
           (start_date + make_interval(months => months_from_anchor))::DATE AS raw_period_start_date
    FROM billing_dates
), charge_lines AS (
    SELECT period_starts.*,
           CASE
               WHEN EXTRACT(DAY FROM raw_period_start_date) < EXTRACT(DAY FROM start_date)
                   THEN raw_period_start_date + 1
               ELSE raw_period_start_date
           END AS period_start_date,
           maintenance_fee > 0
               AND billing_reference_date >= start_date
               AND (end_date IS NULL OR billing_reference_date <= end_date) AS has_maintenance_line
    FROM period_starts
), resolved AS (
    SELECT charge_lines.*,
           CASE rent_billing_cycle
               WHEN 'MONTHLY' THEN billing_reference_date >= start_date
                   AND (end_date IS NULL OR billing_reference_date <= end_date)
               WHEN 'YEARLY' THEN months_from_anchor >= 0
                   AND MOD(months_from_anchor, 12) = 0
                   AND period_start_date >= start_date
                   AND (end_date IS NULL OR period_start_date <= end_date)
               ELSE FALSE
           END AS has_rent_line
    FROM charge_lines
)
SELECT payment_id,
       resolved_tenant_id,
       tenant_billing_policy_id,
       has_rent_line,
       has_maintenance_line,
       CASE
           WHEN has_rent_line AND has_maintenance_line THEN amount - LEAST(amount, maintenance_fee)
           WHEN has_rent_line THEN amount
           WHEN has_maintenance_line THEN 0
           -- 청구 라인이 없는 과거 계약 구간의 납부: 기존 조회 파생과 동일하게 전액 임대료 (V41과 같은 규칙)
           ELSE amount
       END AS rent_amount,
       CASE
           WHEN has_rent_line AND has_maintenance_line THEN LEAST(amount, maintenance_fee)
           WHEN has_maintenance_line THEN amount
           ELSE 0
       END AS maintenance_amount
FROM resolved;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM payment_allocation_backfill
        WHERE resolved_tenant_id IS NULL OR tenant_billing_policy_id IS NULL
    ) THEN
        RAISE EXCEPTION 'Payment allocation backfill requires a tenant and an effective billing policy for every payment';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM payment_allocation_backfill
        WHERE rent_amount < 0 OR maintenance_amount < 0
    ) THEN
        RAISE EXCEPTION 'Payment allocation backfill found a negative payment amount';
    END IF;
END $$;

UPDATE payments payment
SET rent_amount = backfill.rent_amount,
    maintenance_amount = backfill.maintenance_amount
FROM payment_allocation_backfill backfill
WHERE payment.payment_id = backfill.payment_id;

ALTER TABLE payments
    ALTER COLUMN rent_amount SET NOT NULL,
    ALTER COLUMN maintenance_amount SET NOT NULL;

ALTER TABLE payments
    DROP CONSTRAINT payments_allocation_check;

ALTER TABLE payments
    ADD CONSTRAINT payments_allocation_check
        CHECK (
            rent_amount >= 0
            AND maintenance_amount >= 0
            AND rent_amount + maintenance_amount = amount
        );

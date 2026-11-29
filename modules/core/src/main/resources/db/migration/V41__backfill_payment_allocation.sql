-- 납부 배분 원장화의 expand 단계 마무리: 기존 행을 백필한다.
-- V18 이후의 월별 청구 정책 이력을 신뢰하며, 배분이 없는 기존 행은 해당 귀속월의 정책으로 관리비 우선 충당한다.
-- 귀속월에 청구 라인이 없는 행(재계약으로 계약 시작일이 뒤로 이동해 과거 계약 구간에 남은 초기 이력 등)은
-- 기존 조회 파생(PaymentBreakdownAssembler)과 동일하게 전액을 임대료로 확정한다 — 관찰 동작 불변.
-- 컬럼과 양립 CHECK(둘 다 NULL 허용)는 V39가 이미 추가했으므로, EB 롤링 배포 중 이 버전 미포함
-- 구버전 인스턴스가 NULL 배분으로 INSERT/UPDATE해도 깨지지 않는다. NOT NULL·합계 필수 CHECK로의
-- 전환(contract)은 구버전 writer가 모두 사라진 뒤 후속 마이그레이션에서 잔여 NULL 재백필과 함께 수행한다.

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
           -- 청구 라인이 없는 과거 계약 구간의 납부: 기존 조회 파생과 동일하게 전액 임대료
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

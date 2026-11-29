-- 최종 모델 전환용 migration이다. YEARLY 전용 서버·배치·OCR writer와 진행 중 쓰기를 모두
-- 종료한 controlled cutover에서만 실행한다. 롤링 배포의 expand/bridge 단계가 아니다.
-- 금액·정책 적용월·납부 원장·감사 시각은 수정하지 않고 저장 어휘만 바꾼다.
LOCK TABLE tenants, tenant_billing_policies, room_memos IN SHARE ROW EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM tenants WHERE rent_billing_cycle = 'YEARLY' AND end_date IS NULL
    ) THEN
        RAISE EXCEPTION 'ONE_TIME migration requires an actual end date for every YEARLY tenant, including deleted tenants';
    END IF;

    -- 현재 계산과 동일하게 활성 정책만 해석한다. 취소된 정책은 어휘만 이관한다.
    -- 시작월까지 유효한 정책이 없으면 현재 계산의 Tenant fallback을 그대로 보존한다.
    IF EXISTS (
        SELECT 1
        FROM tenants tenant
        JOIN LATERAL (
            SELECT policy.rent_price
            FROM tenant_billing_policies policy
            WHERE policy.tenant_id = tenant.tenant_id
              AND policy.deleted_at IS NULL
              AND policy.effective_from_month <= DATE_TRUNC('month', tenant.start_date)::DATE
            ORDER BY policy.effective_from_month DESC
            LIMIT 1
        ) initial_policy ON TRUE
        WHERE tenant.rent_billing_cycle = 'YEARLY'
          AND initial_policy.rent_price <> tenant.rent_price
    ) THEN
        RAISE EXCEPTION 'ONE_TIME migration requires the initial effective rent to match the tenant total; reconcile explicitly without rewriting the ledger';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM tenants tenant
        JOIN tenant_billing_policies policy ON policy.tenant_id = tenant.tenant_id
        WHERE policy.deleted_at IS NULL
          AND policy.rent_billing_cycle <> tenant.rent_billing_cycle
          AND (tenant.rent_billing_cycle = 'YEARLY' OR policy.rent_billing_cycle = 'YEARLY')
    ) THEN
        RAISE EXCEPTION 'ONE_TIME migration requires tenants and their active billing policies to use the same rent cycle';
    END IF;

    -- 0원 RENT 라인에도 명시 배분은 저장할 수 있었다. 두 번째 연 임대료가 0원이더라도
    -- 실제 임대료 배분 원장이 있으면 라인 제거 후 같은 배분을 수정할 수 없으므로 별도 검토한다.
    -- 삭제 계약의 보존 납부도 대상이며 공개 수정이 불가능한 삭제 납부는 제외한다.
    IF EXISTS (
        SELECT 1
        FROM payments payment
        JOIN tenants tenant ON tenant.tenant_id = payment.tenant_id
        WHERE tenant.rent_billing_cycle = 'YEARLY'
          AND payment.deleted_at IS NULL
          AND payment.rent_amount > 0
          AND DATE_TRUNC('month', payment.billing_month) <> DATE_TRUNC('month', tenant.start_date)
    ) THEN
        RAISE EXCEPTION 'ONE_TIME migration found an active rent allocation outside the initial month; reconcile explicitly without rewriting the ledger';
    END IF;

    -- 기간 일시납의 rent_price는 기간 전체 총액이므로 12개월을 넘는 계약도 그대로 이관한다.
    -- 시작월 이후 종료일까지 적용되는 활성 정책도 같은 총액을 유지해야 한다.
    -- 관리비·납부일 예약과 종료일 뒤의 미사용 정책은 그대로 보존한다.
    IF EXISTS (
        SELECT 1
        FROM tenants tenant
        JOIN tenant_billing_policies policy ON policy.tenant_id = tenant.tenant_id
        WHERE tenant.rent_billing_cycle = 'YEARLY'
          AND policy.deleted_at IS NULL
          AND policy.effective_from_month > DATE_TRUNC('month', tenant.start_date)::DATE
          AND policy.effective_from_month <= tenant.end_date
          AND policy.rent_price <> tenant.rent_price
    ) THEN
        RAISE EXCEPTION 'ONE_TIME migration requires subsequent active rent policies to match the tenant total; reconcile explicitly without rewriting the ledger';
    END IF;
END $$;

ALTER TABLE tenants DROP CONSTRAINT tenants_rent_billing_cycle_check;
ALTER TABLE tenant_billing_policies DROP CONSTRAINT tenant_billing_policies_rent_billing_cycle_check;
ALTER TABLE room_memos DROP CONSTRAINT room_memos_rent_billing_cycle_check;

UPDATE tenants SET rent_billing_cycle = 'ONE_TIME' WHERE rent_billing_cycle = 'YEARLY';
UPDATE tenant_billing_policies SET rent_billing_cycle = 'ONE_TIME' WHERE rent_billing_cycle = 'YEARLY';
UPDATE room_memos SET rent_billing_cycle = 'ONE_TIME' WHERE rent_billing_cycle = 'YEARLY';

ALTER TABLE tenants
    ADD CONSTRAINT tenants_rent_billing_cycle_check CHECK (rent_billing_cycle IN ('MONTHLY', 'ONE_TIME')),
    ADD CONSTRAINT tenants_one_time_end_date_required
        CHECK (rent_billing_cycle <> 'ONE_TIME' OR end_date IS NOT NULL);

ALTER TABLE tenant_billing_policies
    ADD CONSTRAINT tenant_billing_policies_rent_billing_cycle_check
        CHECK (rent_billing_cycle IN ('MONTHLY', 'ONE_TIME'));

ALTER TABLE room_memos
    ADD CONSTRAINT room_memos_rent_billing_cycle_check
        CHECK (rent_billing_cycle IS NULL OR rent_billing_cycle IN ('MONTHLY', 'ONE_TIME'));

ALTER TABLE tenants
    RENAME CONSTRAINT tenants_yearly_prepaid_check TO tenants_one_time_prepaid_check;
ALTER TABLE tenant_billing_policies
    RENAME CONSTRAINT tenant_billing_policies_yearly_prepaid_check TO tenant_billing_policies_one_time_prepaid_check;

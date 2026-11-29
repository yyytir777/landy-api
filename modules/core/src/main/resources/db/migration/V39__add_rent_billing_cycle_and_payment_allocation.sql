-- 연세(연 단위 선납) 지원: 임대료 청구 주기 축과 납부의 명시 배분 컬럼을 추가한다.
-- 기존 데이터는 전부 월세이므로 DEFAULT 'MONTHLY'가 의미를 정확히 보존하고, 데이터 이관·재계산이 없다.
-- 구버전 서버가 rolling deploy 중 tenant를 생성해도 DEFAULT로 안전하다. 모든 구버전 서버가 내려가고
-- 신규 클라이언트가 릴리스된 뒤에만 YEARLY 쓰기가 시작된다(구 클라이언트는 필드 자체를 보내지 않는다).
ALTER TABLE tenants
    ADD COLUMN rent_billing_cycle VARCHAR(16) NOT NULL DEFAULT 'MONTHLY';

ALTER TABLE tenants
    ADD CONSTRAINT tenants_rent_billing_cycle_check
        CHECK (rent_billing_cycle IN ('MONTHLY', 'YEARLY'));

-- DUE 알림의 당월·직전월 2후보 검사와 연 주기 due 계산이 "연 주기는 선불"을 전제한다.
-- 애플리케이션 검증이 뚫려도 스키마가 조합을 차단한다.
ALTER TABLE tenants
    ADD CONSTRAINT tenants_yearly_prepaid_check
        CHECK (rent_billing_cycle = 'MONTHLY' OR billing_timing = 'PREPAID');

ALTER TABLE tenant_billing_policies
    ADD COLUMN rent_billing_cycle VARCHAR(16) NOT NULL DEFAULT 'MONTHLY';

ALTER TABLE tenant_billing_policies
    ADD CONSTRAINT tenant_billing_policies_rent_billing_cycle_check
        CHECK (rent_billing_cycle IN ('MONTHLY', 'YEARLY'));

ALTER TABLE tenant_billing_policies
    ADD CONSTRAINT tenant_billing_policies_yearly_prepaid_check
        CHECK (rent_billing_cycle = 'MONTHLY' OR billing_timing = 'PREPAID');

-- 공실 메모는 세입자 스냅샷 전체가 nullable이다. 기존 세입자 첨부 메모만 당시 유일한 방식인 월 주기로
-- 역채운다(V38의 billing_timing 역채움과 동일 패턴).
ALTER TABLE room_memos
    ADD COLUMN rent_billing_cycle VARCHAR(16);

UPDATE room_memos
SET rent_billing_cycle = 'MONTHLY'
WHERE tenant_id IS NOT NULL;

-- 구버전 서버가 rolling deploy 중 삽입하는 메모는 이 컬럼을 생략한다. 이 기간의 모든 임차인이 MONTHLY이므로
-- 기본값이 실제 의미와 일치한다(V38의 billing_timing DEFAULT와 동일 패턴). 구버전 공실 메모에 생기는
-- MONTHLY sentinel은 tenant_id가 null이면 임차인 스냅샷을 API에서 전체 null로 취급하므로 무해하다.
ALTER TABLE room_memos
    ALTER COLUMN rent_billing_cycle SET DEFAULT 'MONTHLY';

ALTER TABLE room_memos
    ADD CONSTRAINT room_memos_rent_billing_cycle_check
        CHECK (rent_billing_cycle IS NULL OR rent_billing_cycle IN ('MONTHLY', 'YEARLY'));

-- 납부의 명시 배분: 사용자가 임대료·관리비 몫을 직접 입력하면 사실로 저장한다.
-- NULL이면 배분이 저장되지 않은 것으로, 조회 시 충당 규칙(관리비 우선)으로 파생한다.
-- 기존 전 행은 NULL(파생)이므로 백필이 필요 없다.
ALTER TABLE payments
    ADD COLUMN rent_amount BIGINT;

ALTER TABLE payments
    ADD COLUMN maintenance_amount BIGINT;

-- 두 몫은 함께만 저장되고 합계는 항상 총액과 같다. 총액만 수정하는 구버전 서버는 배분 컬럼을 모르지만,
-- 그 UPDATE는 배분을 건드리지 않아 합계가 어긋날 수 있으므로 rolling deploy 중에는 배분 쓰기를
-- 활성화하지 않는다(신규 클라이언트 릴리스 이후에만 명시 배분이 저장된다).
ALTER TABLE payments
    ADD CONSTRAINT payments_allocation_check
        CHECK (
            (rent_amount IS NULL AND maintenance_amount IS NULL)
            OR (
                rent_amount IS NOT NULL
                AND maintenance_amount IS NOT NULL
                AND rent_amount >= 0
                AND maintenance_amount >= 0
                AND rent_amount + maintenance_amount = amount
            )
        );

ALTER TABLE tenants
    ADD COLUMN billing_timing VARCHAR(32) NOT NULL DEFAULT 'PREPAID';

ALTER TABLE tenants
    ADD CONSTRAINT tenants_billing_timing_check
        CHECK (billing_timing IN ('PREPAID', 'POSTPAID'));

-- 구버전 서버가 tenant를 생성하면 이 컬럼을 생략하므로 DEFAULT PREPAID가 기존 의미를 보존한다.
-- rolling deploy 중에는 POSTPAID 쓰기를 활성화하지 않는다. 모든 구버전 서버가 내려간 뒤에만
-- 새 client/admin에서 POSTPAID를 저장한다.
ALTER TABLE tenant_billing_policies
    ADD COLUMN billing_timing VARCHAR(32) NOT NULL DEFAULT 'PREPAID';

ALTER TABLE tenant_billing_policies
    ADD CONSTRAINT tenant_billing_policies_billing_timing_check
        CHECK (billing_timing IN ('PREPAID', 'POSTPAID'));

-- 공실 메모는 세입자 스냅샷 전체가 nullable이다. 기존 세입자 첨부 메모만 당시 유일한 방식인 선불로
-- 역채운다.
ALTER TABLE room_memos
    ADD COLUMN billing_timing VARCHAR(32);

UPDATE room_memos
SET billing_timing = 'PREPAID'
WHERE tenant_id IS NOT NULL;

-- 구버전 서버가 rolling deploy 중 삽입하는 메모는 timing을 생략한다. 이 기간에는 모든 임차인이
-- PREPAID이므로 기본값이 실제 의미와 일치한다. 구버전 공실 메모에는 PREPAID sentinel이 생길 수
-- 있지만 tenant_id가 null인 메모의 임차인 스냅샷은 API에서 전체 null로 취급한다.
ALTER TABLE room_memos
    ALTER COLUMN billing_timing SET DEFAULT 'PREPAID';

ALTER TABLE room_memos
    ADD CONSTRAINT room_memos_billing_timing_check
        CHECK (billing_timing IS NULL OR billing_timing IN ('PREPAID', 'POSTPAID'));

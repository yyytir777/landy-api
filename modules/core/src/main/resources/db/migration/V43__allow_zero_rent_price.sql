-- 월세 0원 계약(예: 관리비만 받거나 무상 임대) 등록을 허용한다.
-- 허용 범위를 넓히는 완화라 구버전 인스턴스와 롤링 배포 중 양립한다 (구버전은 0원을 만들지 않을 뿐).

ALTER TABLE tenant_billing_policies
    DROP CONSTRAINT tenant_billing_policies_rent_price_positive;

ALTER TABLE tenant_billing_policies
    ADD CONSTRAINT tenant_billing_policies_rent_price_non_negative CHECK (rent_price >= 0);

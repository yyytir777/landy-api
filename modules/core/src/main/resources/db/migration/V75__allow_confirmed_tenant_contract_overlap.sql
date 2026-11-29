-- 계약 기간 중복은 저장 요청의 명시적 승인 여부로 검증한다.
-- 공간 이름 유일성·필수 room_id·청구 조건 CHECK와 애플리케이션 기간 검증은 유지한다.
ALTER TABLE tenants DROP CONSTRAINT ex_tenants_room_contract_overlap;

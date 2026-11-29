-- 주차 계약은 V57에서 tenants(contract_type='PARKING')로 합쳐졌고 V58이 별도 스키마를 지웠다.
-- 새 코드에서는 읽기 매핑도 제거하지만, 이전 버전 Hibernate는 값이 NULL이어도 이 컬럼을 SELECT/INSERT한다.
-- 따라서 rolling 배포와 이전 버전 롤백을 위해 컬럼을 유지한다. 모든 이전 실행 주체를 교체한 후 별도
-- migration에서 DROP한다. 이 브랜치의 V66은 아직 배포되지 않았으며 기존 버전 번호는 유지한다.
-- 값이 하나라도 있다면 우리가 모르는 쓰기 경로가 있다는 뜻이므로 은퇴를 중단한다.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM notifications WHERE parking_contract_id IS NOT NULL) THEN
        RAISE EXCEPTION 'notifications.parking_contract_id still holds values: reconcile before dropping';
    END IF;
END;
$$;

-- 인덱스도 이전 실행 주체가 사용하는 동안 유지한다.

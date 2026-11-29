-- 주차면 도메인을 제거하고 주차 계약을 기존 건물 또는 독립 주차장에 직접 연결한다.
-- 구버전 앱 서버가 이 스키마에 쓰면 안 되므로 기존 서버를 모두 중지한 뒤 함께 전환한다.
-- parking_spaces의 이름·메모는 더 이상 사용하지 않으며 테이블 제거 시 함께 삭제된다.
-- 계약·청구 정책·납부·알림의 ID와 이력은 유지한다. 이 마이그레이션은 한 트랜잭션으로 실행한다.
LOCK TABLE properties, parking_spaces, parking_contracts IN ACCESS EXCLUSIVE MODE;

ALTER TABLE parking_contracts
    ADD COLUMN property_id BIGINT;

-- 과거에 삭제한 계약과 주차면도 이관한다. 논리적 FK만 있으므로 잘못된 참조를 먼저 차단한다.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM parking_contracts pc
        LEFT JOIN parking_spaces ps ON ps.parking_space_id = pc.parking_space_id
        LEFT JOIN properties p ON p.property_id = ps.property_id
        WHERE ps.parking_space_id IS NULL
           OR p.property_id IS NULL
           OR p.user_id IS DISTINCT FROM pc.user_id
    ) THEN
        RAISE EXCEPTION 'parking contract property migration: missing parking space, missing property, or mismatched property owner';
    END IF;
END;
$$;

UPDATE parking_contracts pc
SET property_id = ps.property_id
FROM parking_spaces ps
WHERE ps.parking_space_id = pc.parking_space_id;

ALTER TABLE parking_contracts
    ALTER COLUMN property_id SET NOT NULL;

-- 같은 자산에서 여러 차량이 동시에 계약할 수 있으므로 기간 배타 제약을 자산 단위로 옮기지 않는다.
ALTER TABLE parking_contracts
    DROP CONSTRAINT ex_parking_contracts_space_period_overlap;

DROP INDEX ix_parking_contracts_user_space_start;

CREATE INDEX ix_parking_contracts_property_active
    ON parking_contracts (property_id)
    WHERE deleted_at IS NULL;

CREATE INDEX ix_parking_contracts_user_created_active
    ON parking_contracts (user_id, created_at DESC)
    WHERE deleted_at IS NULL;

ALTER TABLE parking_contracts
    DROP COLUMN parking_space_id;

DROP TABLE parking_spaces;

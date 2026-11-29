-- App Store 심사용 예약 대역(010-0000-XXXX)은 심사 계정끼리 같은 번호로 가입을 마칠 수 있게 유니크 제약에서 뺀다.
-- 이 대역은 실제 가입자에게 배정되지 않는다. 대역 안에서 어떤 번호를 심사용으로 쓸지는
-- phone-verification.review-phone 설정이 정하고, 그 번호에는 SMS를 보내지 않는다(ReviewPhonePolicy).
-- 그 밖의 번호는 기존과 같이 DRAFT 이후 상태의 active 유저가 같은 번호를 둘 이상 가질 수 없다.

DROP INDEX IF EXISTS users_phone_unique;

CREATE UNIQUE INDEX users_phone_unique
    ON users (phone)
    WHERE deleted_at IS NULL
      AND user_status <> 'DRAFT'
      AND phone NOT LIKE '010-0000-%';

-- 대역 조건이 붙은 위 인덱스는 번호 중복 조회(phone = ? AND user_status <> 'DRAFT' AND deleted_at IS NULL)가 쓰지 못한다.
-- 조회와 같은 조건의 인덱스를 따로 둬 중복 조회가 순차 탐색으로 바뀌지 않게 한다.
CREATE INDEX idx_users_phone_active
    ON users (phone)
    WHERE deleted_at IS NULL
      AND user_status <> 'DRAFT';

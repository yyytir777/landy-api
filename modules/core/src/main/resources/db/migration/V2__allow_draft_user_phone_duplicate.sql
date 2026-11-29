-- DRAFT 유저끼리는 같은 전화번호 인증 시도를 허용한다.
-- DRAFT 이후 상태에서는 같은 전화번호를 가진 active 유저가 2명 이상 존재할 수 없다.

DROP INDEX IF EXISTS users_phone_unique;

CREATE UNIQUE INDEX users_phone_unique
    ON users (phone)
    WHERE deleted_at IS NULL
      AND user_status <> 'DRAFT';

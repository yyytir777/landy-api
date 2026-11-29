-- OAuth 유저 식별 기준을 provider/sub에서 provider/email로 변경한다.
-- 기존 행은 마이그레이션 확인을 위해 기존 sub 값을 email에 복사한다.

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS email VARCHAR(255);

UPDATE users
SET email = sub
WHERE email IS NULL;

ALTER TABLE users
    ALTER COLUMN email SET NOT NULL;

DROP INDEX IF EXISTS users_provider_sub_unique;

CREATE UNIQUE INDEX IF NOT EXISTS users_provider_email_unique
    ON users (provider, email)
    WHERE deleted_at IS NULL;

ALTER TABLE users
    DROP COLUMN IF EXISTS sub;

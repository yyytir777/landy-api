-- users.role 추가 (어드민 인가)
-- 기존 행은 DEFAULT 'USER'로 채워진다.
-- (Flyway 도입 전 docs/sql/users_add_role.sql 로 수동 적용했을 수 있어 idempotent 하게 작성)
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS role VARCHAR(255) NOT NULL DEFAULT 'USER';

DO $$ BEGIN
    ALTER TABLE users ADD CONSTRAINT users_role_check CHECK (role IN ('USER', 'ADMIN'));
EXCEPTION WHEN duplicate_object THEN NULL;
END $$;

-- ── 첫 어드민 시드 (부트스트랩) ──────────────────────────────
-- 운영자가 앱/어드민에서 카카오·구글 로그인을 1회 한 뒤,
-- 본인 행을 찾아 ADMIN으로 승격한다.
--
--   SELECT user_id, provider, sub FROM users ORDER BY user_id;
--   UPDATE users SET role = 'ADMIN' WHERE user_id = <본인 user_id>;

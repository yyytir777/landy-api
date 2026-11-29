-- cryptographic expiry 뒤에는 active/deleted 상태와 무관하게 token row를 작은 batch로 hard-delete한다.
-- full index가 하나의 ORDER BY/LIMIT plan으로 두 상태를 함께 처리한다. 새 index가 준비된 뒤 V25의
-- active-only expiry index를 concurrent drop해 쓰기 증폭과 OR/partial-index 의존을 피한다.
CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_refresh_tokens_expires_all
    ON refresh_tokens (expires_at, refresh_token_id);

DROP INDEX CONCURRENTLY IF EXISTS ix_refresh_tokens_expires;

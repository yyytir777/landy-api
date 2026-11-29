-- Google OAuth 클라이언트·광고 계정별 암호화된 서버 credential이다. 사용자 세션 토큰과 수명을 공유하지 않는다.
CREATE TABLE admin_google_ads_credentials (
    credential_key VARCHAR(64) PRIMARY KEY,
    encrypted_refresh_token TEXT NOT NULL,
    updated_by BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

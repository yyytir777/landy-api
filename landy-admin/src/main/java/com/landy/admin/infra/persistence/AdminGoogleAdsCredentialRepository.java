package com.landy.admin.infra.persistence;

import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

/** 관리자 연동만 사용하는 행이다. 토큰 원문을 SQL 파라미터에 전달하지 않는다. */
@Repository
@RequiredArgsConstructor
public class AdminGoogleAdsCredentialRepository {
    private final JdbcClient jdbcClient;

    public Optional<String> find(String key) {
        return jdbcClient
                .sql("SELECT encrypted_refresh_token FROM admin_google_ads_credentials WHERE credential_key = :key")
                .param("key", key)
                .query(String.class)
                .optional();
    }

    public void save(String key, String ciphertext, Long adminId) {
        jdbcClient
                .sql("""
                INSERT INTO admin_google_ads_credentials (credential_key, encrypted_refresh_token, updated_by, created_at, updated_at)
                VALUES (:key, :ciphertext, :adminId, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                ON CONFLICT (credential_key) DO UPDATE SET encrypted_refresh_token = EXCLUDED.encrypted_refresh_token,
                    updated_by = EXCLUDED.updated_by, updated_at = CURRENT_TIMESTAMP
                """)
                .param("key", key)
                .param("ciphertext", ciphertext)
                .param("adminId", adminId)
                .update();
    }
}

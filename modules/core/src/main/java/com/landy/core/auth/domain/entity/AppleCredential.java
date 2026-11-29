package com.landy.core.auth.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;

@Entity
@Table(name = "apple_credentials")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AppleCredential extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "apple_credential_id")
    private Long appleCredentialId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "subject", nullable = false)
    private String subject;

    @Column(name = "encrypted_refresh_token", nullable = false)
    private String encryptedRefreshToken;

    private AppleCredential(Long userId, String subject, String encryptedRefreshToken) {
        this.userId = userId;
        this.subject = subject;
        this.encryptedRefreshToken = encryptedRefreshToken;
    }

    public static AppleCredential create(Long userId, String subject, String encryptedRefreshToken) {
        return new AppleCredential(userId, subject, encryptedRefreshToken);
    }
}

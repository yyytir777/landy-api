package com.landy.core.auth.domain.entity;

import java.time.LocalDateTime;
import java.util.Objects;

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
@Table(name = "phone_verifications")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PhoneVerification extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "phone_verification_id")
    private Long phoneVerificationId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    // 기존 행은 발송 번호를 복원할 수 없어 null로 남으며 인증 시 거절한다.
    @Column(name = "phone")
    private String phone;

    @Column(name = "code", nullable = false, length = 6)
    private String code;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "attempts", nullable = false)
    private Integer attempts;

    private PhoneVerification(final Long userId, final String phone, final String code, final LocalDateTime expiresAt) {
        this.userId = userId;
        this.phone = Objects.requireNonNull(phone, "phone");
        this.code = code;
        this.expiresAt = expiresAt;
        this.attempts = 0;
    }

    public static PhoneVerification create(
            final Long userId, final String phone, final String code, final LocalDateTime expiresAt) {
        return new PhoneVerification(userId, phone, code, expiresAt);
    }

    public boolean matchesPhone(String phone) {
        return this.phone != null && this.phone.equals(phone);
    }

    public boolean isActive(final LocalDateTime now) {
        return !isDeleted() && expiresAt.isAfter(now);
    }
}

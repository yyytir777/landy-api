package com.landy.admin.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 관리자 대행 탈퇴가 Apple 토큰 철회에 쓰는 apple_credentials 행이다. 가입·재연결은 사용자 경로가 소유하고, 관리자는 철회할 토큰을
 * 읽고 탈퇴 트랜잭션 끝에서 행을 물리 삭제만 한다.
 *
 * <p>같은 테이블을 매핑하는 core 엔티티와 테스트 H2 스키마(create-drop)를 함께 만들므로 컬럼 정의는 core {@code AppleCredential}과
 * 같게 둔다. 관리자는 행을 만들거나 고치지 않으므로 모든 컬럼을 읽기 전용으로 둔다.
 */
@Entity(name = "AdminAppleCredential")
@Table(name = "apple_credentials")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminAppleCredential extends AdminBaseEntity {

    // 관리자는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 core 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "apple_credential_id")
    private Long appleCredentialId;

    @Column(name = "user_id", nullable = false, insertable = false, updatable = false)
    private Long userId;

    @Column(name = "subject", nullable = false, insertable = false, updatable = false)
    private String subject;

    @Column(name = "encrypted_refresh_token", nullable = false, insertable = false, updatable = false)
    private String encryptedRefreshToken;
}

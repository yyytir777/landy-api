package com.landy.admin.domain.entity;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminOAuthProvider;
import com.landy.admin.domain.type.AdminUserStatus;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 관리자가 보고 고치는 users 행이다. 가입·전화 인증·온보딩은 사용자 경로가 소유하고, 관리자는 역할·알림 설정·대행 탈퇴 표시만 바꾼다.
 *
 * <p>관리자는 사용자 행을 만들지 않으며 가입 정보는 읽기 전용이다. 사용자 경로가 같은 행의 설정·전화번호·탈퇴 시각을 동시에 바꾸므로
 * 바뀐 컬럼만 쓰도록 {@link DynamicUpdate}로 갱신한다. 전체 컬럼 UPDATE가 탈퇴 커밋의 {@code deleted_at}을 stale null로 되돌려
 * 계정이 부활하는 것을 막는 규칙이다. role은 삭제되지 않은 행만 고치는 bulk UPDATE로 바꾼다.
 *
 * <p>같은 테이블을 매핑하는 두 엔티티가 테스트 H2 스키마(create-drop)를 함께 만들므로 공통 컬럼 정의는 core {@code User}와
 * 같게 둔다. core는 role을 넣지 않으므로 V3 마이그레이션의 기본값을 {@link ColumnDefault}로 맞춘다.
 */
@Entity(name = "AdminUserAccount")
@Table(name = "users")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminUserAccount extends AdminBaseEntity {

    // 관리자는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 core User와 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long userId;

    /** 스토어 고객 식별자는 가입이 만들고, 관리자는 읽기만 한다. */
    @ColumnDefault("gen_random_uuid()")
    @Column(name = "user_uuid", nullable = false, unique = true, insertable = false, updatable = false)
    private UUID userUuid;

    @Column(name = "phone", insertable = false, updatable = false)
    private String phone;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false, insertable = false, updatable = false)
    private AdminOAuthProvider provider;

    @Column(name = "email", nullable = false, insertable = false, updatable = false)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(name = "user_status", nullable = false, insertable = false, updatable = false)
    private AdminUserStatus userStatus;

    @Column(name = "notify_due", nullable = false, insertable = false)
    private Boolean notifyDue;

    /**
     * 이 계정의 세입자 알림톡을 내보낼지다. 임차인별 {@code due_alimtalk_enabled}와 별개의 계정 단위 토글이며, 끄면 임차인별 설정과
     * 무관하게 전부 멈춘다.
     */
    @ColumnDefault("true")
    @Column(name = "alimtalk_enabled", nullable = false, insertable = false)
    private Boolean alimtalkEnabled;

    @Column(name = "notify_overdue", nullable = false, insertable = false)
    private Boolean notifyOverdue;

    @Column(name = "notify_contract_expiry", nullable = false, insertable = false)
    private Boolean notifyContractExpiry;

    /** 계약 시작 3일 전 임대인 알림이다. 명시적으로 켠 계정에만 생성한다. */
    @ColumnDefault("false")
    @Column(name = "notify_contract_start", nullable = false, insertable = false)
    private Boolean notifyContractStart;

    @Enumerated(EnumType.STRING)
    @ColumnDefault("'USER'")
    @Column(name = "role", nullable = false, insertable = false)
    private UserRole role;

    public boolean isAdmin() {
        return this.role == UserRole.ADMIN;
    }

    /** 사용자 경로와 같은 판정이다. 관리자 상세는 이 값을 그대로 보여 준다. */
    public boolean isAlimtalkEnabled() {
        return Boolean.TRUE.equals(this.alimtalkEnabled);
    }

    /**
     * 임대인 알림 설정을 부분 변경한다. null인 값은 유지하고 명시한 false는 반영한다. 사용자 경로의 설정 변경과 같은 의미라, 같은 값을
     * 다시 보내면 바뀐 컬럼이 없어 행도 갱신 시각도 그대로다.
     */
    public void updateNotification(
            Boolean notifyDue,
            Boolean notifyOverdue,
            Boolean notifyContractExpiry,
            Boolean notifyContractStart,
            Boolean alimtalkEnabled) {
        updateAlimtalkEnabled(alimtalkEnabled);
        if (notifyDue != null) {
            this.notifyDue = notifyDue;
        }
        if (notifyOverdue != null) {
            this.notifyOverdue = notifyOverdue;
        }
        if (notifyContractExpiry != null) {
            this.notifyContractExpiry = notifyContractExpiry;
        }
        if (notifyContractStart != null) {
            this.notifyContractStart = notifyContractStart;
        }
    }

    /** 계정 단위 세입자 알림톡 토글이다. null이면 유지한다. */
    public void updateAlimtalkEnabled(Boolean alimtalkEnabled) {
        if (alimtalkEnabled != null) {
            this.alimtalkEnabled = alimtalkEnabled;
        }
    }
}

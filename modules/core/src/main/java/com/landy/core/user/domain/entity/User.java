package com.landy.core.user.domain.entity;

import java.time.LocalDateTime;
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
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.domain.vo.FeedbackDetail;
import com.landy.core.global.entity.BaseEntity;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.domain.type.WithdrawalReason;

@Entity
@Table(name = "users")
// 동시 설정 PATCH의 전체-컬럼 UPDATE가 탈퇴 커밋의 deleted_at을 stale null로 되돌리지 않도록 변경 컬럼만 UPDATE한다.
// 관리자 인가용 role 컬럼은 사용자 경로가 읽지 않아 매핑하지 않는다. 가입 INSERT는 DB 기본값 USER를 쓴다.
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long userId;

    @ColumnDefault("gen_random_uuid()")
    @Column(name = "user_uuid", nullable = false, updatable = false)
    private UUID userUuid;

    @Column(name = "phone")
    private String phone;

    @Enumerated(EnumType.STRING)
    @Column(name = "provider", nullable = false)
    private OAuthProvider provider;

    @Column(name = "email", nullable = false)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(name = "user_status", nullable = false)
    private UserStatus userStatus;

    @Column(name = "notify_due", nullable = false)
    private Boolean notifyDue;

    /**
     * 이 계정의 세입자 알림톡을 내보낼지다. 임차인별 {@code dueAlimtalkEnabled}가 "이 세입자에게 보낼까"라면
     * 이 값은 "이 계정의 알림톡을 내보낼까"다. 임대인이 설정에서 직접 켜고 끈다.
     *
     * <p>기본값은 켜짐이다. 실제로 나갈지는 임차인별 설정(기본 꺼짐)이 결정하므로, 이 값까지 꺼짐으로 두면
     * 임대인이 임차인을 켜도 이유 없이 아무것도 나가지 않는다. 이 값을 끄면 임차인별 설정과 무관하게 전부 멈춘다.
     */
    @ColumnDefault("true")
    @Column(name = "alimtalk_enabled", nullable = false)
    private Boolean alimtalkEnabled;

    @Column(name = "notify_overdue", nullable = false)
    private Boolean notifyOverdue;

    @Column(name = "notify_contract_expiry", nullable = false)
    private Boolean notifyContractExpiry;

    /** 계약 시작 3일 전 임대인 알림이다. 명시적으로 켠 계정에만 생성한다. */
    @ColumnDefault("false")
    @Column(name = "notify_contract_start", nullable = false)
    private Boolean notifyContractStart;

    @Column(name = "sms_template_seeded_at")
    private LocalDateTime smsTemplateSeededAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "withdrawal_reason", length = 64)
    private WithdrawalReason withdrawalReason;

    @Column(name = "withdrawal_reason_detail", length = 500)
    private String withdrawalReasonDetail;

    @Builder
    private User(final String phone, final OAuthProvider provider, final String email, final UserStatus userStatus) {
        this.userUuid = UUID.randomUUID();
        this.phone = phone;
        this.provider = provider;
        this.email = email;
        this.userStatus = userStatus != null ? userStatus : UserStatus.DRAFT;
        this.notifyDue = true;
        this.alimtalkEnabled = true;
        this.notifyOverdue = true;
        this.notifyContractExpiry = true;
        this.notifyContractStart = false;
    }

    public void updatePhone(String phone) {
        this.phone = phone;
    }

    public void completePhoneVerification() {
        this.userStatus = UserStatus.VERIFIED;
    }

    public void completeOnboarding() {
        this.userStatus = UserStatus.ONBOARDED;
    }

    public boolean isPhoneVerified() {
        return this.userStatus != UserStatus.DRAFT;
    }

    public boolean isAlimtalkEnabled() {
        return Boolean.TRUE.equals(this.alimtalkEnabled);
    }

    /** 임대인이 알림 설정 변경으로 바꾸는 값이다. 관리자도 자체 매핑으로 같은 컬럼을 바꾼다. notify_* 넷과 같은 취급이다. */
    private void updateAlimtalkEnabled(Boolean alimtalkEnabled) {
        if (alimtalkEnabled != null) {
            this.alimtalkEnabled = alimtalkEnabled;
        }
    }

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

    public void markSmsTemplateSeeded(LocalDateTime seededAt) {
        this.smsTemplateSeededAt = seededAt;
    }

    /** 계정의 삭제 표시 여부와 관계없이 영구 보관하는 탈퇴 의견이다. */
    public void recordWithdrawalFeedback(WithdrawalReason reason, FeedbackDetail reasonDetail) {
        this.withdrawalReason = reason;
        this.withdrawalReasonDetail = reasonDetail.value();
    }
}

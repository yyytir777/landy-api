package com.landy.admin.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 관리자 화면이 보는 fcm_tokens 행이다. 기기 등록은 사용자 경로가 소유하고, 관리자는 조회·silent wakeup 구독 표시의 수동
 * 변경·soft delete와 관리자 발송이 무효로 판정한 토큰의 값 기준 물리 삭제만 한다.
 *
 * <p>관리자는 토큰 행을 만들지 않으며 사용자·값·플랫폼은 읽기 전용이다. 사용자 경로의 native upsert가 같은 행의 소유자와
 * 삭제 시각을 바꾸므로, 바뀐 컬럼만 쓰도록 {@link DynamicUpdate}로 갱신해 그 변경을 덮어쓰지 않는다.
 *
 * <p>같은 테이블을 매핑하는 두 엔티티가 테스트 H2 스키마(create-drop)를 함께 만들므로 공통 컬럼 정의는 core 매핑과 같게 둔다.
 */
@Entity(name = "AdminFcmToken")
@Table(name = "fcm_tokens")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminFcmToken extends AdminBaseEntity {

    // 관리자는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 core 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "fcm_token_id")
    private Long fcmTokenId;

    @Column(name = "user_id", nullable = false, insertable = false, updatable = false)
    private Long userId;

    @Column(name = "value", nullable = false, length = 512, unique = true, insertable = false, updatable = false)
    private String value;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false, insertable = false, updatable = false)
    private AdminPlatform platform;

    @Column(name = "silent_wakeup_subscribed", nullable = false, insertable = false)
    private Boolean silentWakeupSubscribed;

    /** 토픽 구독 변경이 성공한 뒤 관리자 화면의 구독 표시를 켠다. */
    public void markSilentWakeupSubscribed() {
        this.silentWakeupSubscribed = true;
    }

    /** 토픽 구독 해제가 성공한 뒤 관리자 화면의 구독 표시를 끈다. */
    public void markSilentWakeupUnsubscribed() {
        this.silentWakeupSubscribed = false;
    }
}

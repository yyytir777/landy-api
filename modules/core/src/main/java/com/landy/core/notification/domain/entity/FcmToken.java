package com.landy.core.notification.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.notification.domain.type.Platform;

@Entity
@Table(name = "fcm_tokens")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FcmToken extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "fcm_token_id")
    private Long fcmTokenId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "value", nullable = false, length = 512, unique = true)
    private String value;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false)
    private Platform platform;

    // 사용자 경로는 native upsert(FALSE)와 구독 성공 리스너(TRUE)로만 이 컬럼을 쓴다. 엔티티로 행을 만들 때 NOT NULL 값을
    // 채우고 엔티티 기반 테스트 스키마에 컬럼을 남기려고 매핑만 유지한다. 관리자 조회·수동 변경은 landy-admin 매핑이 맡는다.
    @Getter(AccessLevel.NONE)
    @Column(name = "silent_wakeup_subscribed", nullable = false)
    private Boolean silentWakeupSubscribed;

    @Builder
    private FcmToken(final Long userId, final String value, final Platform platform) {
        this.userId = userId;
        this.value = value;
        this.platform = platform;
        this.silentWakeupSubscribed = false;
    }
}

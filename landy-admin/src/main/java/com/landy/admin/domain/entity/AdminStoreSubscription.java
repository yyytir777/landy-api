package com.landy.admin.domain.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminSubscriptionEnvironment;
import com.landy.admin.global.entity.AdminBaseEntity;

/** 관리자는 확인된 스토어 결과를 읽기만 한다. 혜택 부여는 grant, 원천 갱신은 DB 요청으로 처리한다. */
@Entity(name = "AdminStoreSubscription")
@Table(name = "store_subscriptions")
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminStoreSubscription extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "store_subscription_id")
    private Long storeSubscriptionId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "environment", nullable = false, length = 16)
    private AdminSubscriptionEnvironment environment;

    @Column(name = "revenuecat_subscription_id", nullable = false, length = 255)
    private String revenuecatSubscriptionId;

    @Column(name = "product_id", nullable = false, length = 255)
    private String productId;

    /** core와 같이 한 번도 카탈로그에 없던 Pro 상품이면 비어 있다. */
    @Column(name = "product_identifier", length = 255)
    private String productIdentifier;

    @Column(name = "plan", length = 16)
    private String plan;

    @Column(name = "store", nullable = false, length = 32)
    private String store;

    @Column(name = "status", nullable = false, length = 48)
    private String status;

    @Column(name = "gives_access", nullable = false)
    private boolean givesAccess;

    @Column(name = "auto_renewal_status", nullable = false, length = 48)
    private String autoRenewalStatus;

    @Column(name = "current_period_end")
    private Instant currentPeriodEnd;

    @Column(name = "access_end")
    private Instant accessEnd;

    @Column(name = "verified_access_until")
    private Instant verifiedAccessUntil;

    @Column(name = "management_url", length = 2048)
    private String managementUrl;

    @Column(name = "fetched_at", nullable = false)
    private Instant fetchedAt;

    @Column(name = "applied_generation", nullable = false)
    private long appliedGeneration;

    public Instant accessBound() {
        return verifiedAccessUntil != null ? verifiedAccessUntil : accessEnd;
    }

    public boolean hasAccess(Instant now) {
        Instant bound = accessBound();
        return !isDeleted() && givesAccess && bound != null && now.isBefore(bound);
    }
}

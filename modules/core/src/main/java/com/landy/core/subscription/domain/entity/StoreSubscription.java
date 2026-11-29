package com.landy.core.subscription.domain.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.subscription.domain.type.SubscriptionEnvironment;

/** RC subscription별 현재 귀속은 한 행이다. 서버 grant는 이 엔티티에 기록하지 않는다. */
@Entity
@Table(
        name = "store_subscriptions",
        uniqueConstraints = @UniqueConstraint(columnNames = {"environment", "revenuecat_subscription_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StoreSubscription extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "store_subscription_id")
    private Long storeSubscriptionId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "environment", nullable = false, length = 16)
    private SubscriptionEnvironment environment;

    @Column(name = "revenuecat_subscription_id", nullable = false, length = 255)
    private String revenuecatSubscriptionId;

    @Column(name = "product_id", nullable = false, length = 255)
    private String productId;

    /** 카탈로그로 확인한 스토어 SKU다. 한 번도 카탈로그에 없던 Pro 상품이면 비어 있다. */
    @Column(name = "product_identifier", length = 255)
    private String productIdentifier;

    /** 카탈로그로 확인한 요금제다. 한 번도 카탈로그에 없던 Pro 상품이면 비어 있다. */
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

    @Builder
    private StoreSubscription(
            Long userId,
            SubscriptionEnvironment environment,
            String revenuecatSubscriptionId,
            String productId,
            String productIdentifier,
            String plan,
            String store,
            String status,
            boolean givesAccess,
            String autoRenewalStatus,
            Instant currentPeriodEnd,
            Instant accessEnd,
            Instant verifiedAccessUntil,
            String managementUrl,
            Instant fetchedAt,
            long appliedGeneration) {
        this.userId = userId;
        this.environment = environment;
        this.revenuecatSubscriptionId = revenuecatSubscriptionId;
        this.productId = productId;
        this.productIdentifier = productIdentifier;
        this.plan = plan;
        this.store = store;
        this.status = status;
        this.givesAccess = givesAccess;
        this.autoRenewalStatus = autoRenewalStatus;
        this.currentPeriodEnd = currentPeriodEnd;
        this.accessEnd = accessEnd;
        this.verifiedAccessUntil = verifiedAccessUntil;
        this.managementUrl = managementUrl;
        this.fetchedAt = fetchedAt;
        this.appliedGeneration = appliedGeneration;
    }

    /** 귀속 변경은 그룹 소유권 작업 안에서만 호출한다. 삭제된 옛 계정 자체는 복원하지 않는다. */
    public void applyVerified(StoreSubscription snapshot, boolean ownershipChange) {
        if (!userId.equals(snapshot.userId) && !ownershipChange)
            throw new IllegalStateException("Subscription owner conflict");
        userId = snapshot.userId;
        // 상품이 카탈로그에서 빠져 확인 값이 비면 구매 당시 확인한 SKU·요금제를 그대로 표시한다.
        if (snapshot.plan != null || !productId.equals(snapshot.productId)) {
            productIdentifier = snapshot.productIdentifier;
            plan = snapshot.plan;
        }
        productId = snapshot.productId;
        store = snapshot.store;
        status = snapshot.status;
        givesAccess = snapshot.givesAccess;
        autoRenewalStatus = snapshot.autoRenewalStatus;
        currentPeriodEnd = snapshot.currentPeriodEnd;
        accessEnd = snapshot.accessEnd;
        verifiedAccessUntil = snapshot.verifiedAccessUntil;
        managementUrl = snapshot.managementUrl;
        fetchedAt = snapshot.fetchedAt;
        appliedGeneration = snapshot.appliedGeneration;
        restore();
    }

    /** 완전한 원천 목록에서 사라진 현재 귀속은 종료한다. grant에는 영향을 주지 않는다. */
    public void markAbsent(Instant now, long generation) {
        givesAccess = false;
        status = "EXPIRED";
        verifiedAccessUntil = null;
        fetchedAt = now;
        appliedGeneration = generation;
    }

    public Instant accessBound() {
        return verifiedAccessUntil != null ? verifiedAccessUntil : accessEnd;
    }

    public boolean hasAccess(Instant now) {
        Instant bound = accessBound();
        return !isDeleted() && givesAccess && bound != null && now.isBefore(bound);
    }
}

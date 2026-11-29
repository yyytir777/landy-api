package com.landy.core.rental.room.domain.entity;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;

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
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;

/**
 * 호실에 남기는 메모. 작성 시점 세입자 데이터를 선택적으로 함께 남긴다.
 *
 * <p>임차인이 나중에 삭제·수정돼도 작성 시점 기록이 그대로 남아야 하므로 세입자 데이터는
 * 스냅샷 컬럼으로 복사 저장한다(sms의 SmsRecipient와 같은 방식). {@code tenantId}는 참조용
 * 논리 FK일 뿐, 표시값은 이 행이 들고 있는 스냅샷을 쓴다. 스냅샷은 작성 시점에 고정되며
 * 메모 수정 시에도 갱신하지 않는다.
 */
@Entity
@Table(name = "room_memos")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RoomMemo extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "room_memo_id")
    private Long roomMemoId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "room_id", nullable = false)
    private Long roomId;

    @Column(name = "content", nullable = false, length = 2000)
    private String content;

    @Column(name = "pinned_at")
    private LocalDateTime pinnedAt;

    @Column(name = "tenant_id")
    private Long tenantId;

    @Column(name = "tenant_name")
    private String tenantName;

    @Column(name = "tenant_phone", length = 20)
    private String tenantPhone;

    @Column(name = "rent_price")
    private Long rentPrice;

    @Column(name = "maintenance_fee")
    private Long maintenanceFee;

    @Column(name = "deposit_amount")
    private Long depositAmount;

    @Column(name = "payment_day")
    private Integer paymentDay;

    /** 메모 작성 시점 임차인의 청구 시점 스냅샷이다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "billing_timing", length = 32)
    private BillingTiming billingTiming;

    /** 작성 당시 임대료 청구 주기 스냅샷이다. 공실 메모나 컬럼 추가 전 메모는 null이다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "rent_billing_cycle", length = 16)
    private BillingCycle rentBillingCycle;

    @Column(name = "contract_start_date")
    private LocalDate contractStartDate;

    @Column(name = "contract_end_date")
    private LocalDate contractEndDate;

    @Builder
    private RoomMemo(
            final Long userId,
            final Long roomId,
            final String content,
            final Long tenantId,
            final String tenantName,
            final String tenantPhone,
            final Long rentPrice,
            final Long maintenanceFee,
            final Long depositAmount,
            final Integer paymentDay,
            final BillingTiming billingTiming,
            final BillingCycle rentBillingCycle,
            final LocalDate contractStartDate,
            final LocalDate contractEndDate) {
        this.userId = userId;
        this.roomId = roomId;
        this.content = content;
        this.tenantId = tenantId;
        this.tenantName = tenantName;
        this.tenantPhone = tenantPhone;
        this.rentPrice = rentPrice;
        this.maintenanceFee = maintenanceFee;
        this.depositAmount = depositAmount;
        this.paymentDay = paymentDay;
        this.billingTiming = billingTiming;
        this.rentBillingCycle = rentBillingCycle;
        this.contractStartDate = contractStartDate;
        this.contractEndDate = contractEndDate;
    }

    public void updateContent(String content) {
        this.content = content;
    }

    public void pin(LocalDateTime pinnedAt) {
        if (this.pinnedAt == null) {
            this.pinnedAt = Objects.requireNonNull(pinnedAt);
        }
    }

    public void unpin() {
        this.pinnedAt = null;
    }
}

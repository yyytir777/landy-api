package com.landy.core.fixture;

import java.time.LocalDateTime;

import com.landy.core.rental.room.domain.entity.RoomMemo;
import com.landy.core.rental.tenant.domain.type.BillingTiming;

public final class RoomMemoFixture {

    private RoomMemoFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long roomMemoId;
        private Long userId = 1L;
        private Long roomId = 1L;
        private String content = "보일러 점검 예정";
        private LocalDateTime pinnedAt;
        private Long tenantId;
        private String tenantName;
        private Long rentPrice;
        private Long maintenanceFee;
        private Long depositAmount;
        private Integer paymentDay;
        private BillingTiming billingTiming;
        private LocalDateTime createdAt;
        private LocalDateTime deletedAt;

        private Builder() {}

        public Builder roomMemoId(Long roomMemoId) {
            this.roomMemoId = roomMemoId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder roomId(Long roomId) {
            this.roomId = roomId;
            return this;
        }

        public Builder content(String content) {
            this.content = content;
            return this;
        }

        public Builder pinnedAt(LocalDateTime pinnedAt) {
            this.pinnedAt = pinnedAt;
            return this;
        }

        public Builder tenantId(Long tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder tenantName(String tenantName) {
            this.tenantName = tenantName;
            return this;
        }

        public Builder rentPrice(Long rentPrice) {
            this.rentPrice = rentPrice;
            return this;
        }

        public Builder maintenanceFee(Long maintenanceFee) {
            this.maintenanceFee = maintenanceFee;
            return this;
        }

        public Builder depositAmount(Long depositAmount) {
            this.depositAmount = depositAmount;
            return this;
        }

        public Builder paymentDay(Integer paymentDay) {
            this.paymentDay = paymentDay;
            return this;
        }

        public Builder billingTiming(BillingTiming billingTiming) {
            this.billingTiming = billingTiming;
            return this;
        }

        public Builder createdAt(LocalDateTime createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public Builder deletedAt(LocalDateTime deletedAt) {
            this.deletedAt = deletedAt;
            return this;
        }

        public RoomMemo build() {
            RoomMemo memo = RoomMemo.builder()
                    .userId(userId)
                    .roomId(roomId)
                    .content(content)
                    .tenantId(tenantId)
                    .tenantName(tenantName)
                    .rentPrice(rentPrice)
                    .maintenanceFee(maintenanceFee)
                    .depositAmount(depositAmount)
                    .paymentDay(paymentDay)
                    .billingTiming(
                            billingTiming != null ? billingTiming : tenantId != null ? BillingTiming.PREPAID : null)
                    .build();
            if (pinnedAt != null) {
                memo.pin(pinnedAt);
            }
            FixtureReflectionSupport.setField(memo, "roomMemoId", roomMemoId);
            FixtureReflectionSupport.setBaseFields(memo, createdAt, null, deletedAt);
            return memo;
        }
    }
}

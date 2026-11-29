package com.landy.core.fixture;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;

public final class TenantFixture {

    private TenantFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long tenantId;
        private Long userId = 1L;
        private Long propertyId = 1L;
        private Long roomId = 1L;
        private String name = "홍길동";
        private String phone = "010-1234-5678";
        private Long rentPrice = 500_000L;
        private Long maintenanceFee = 0L;
        private Long depositAmount = 0L;
        private Integer paymentDay = 5;
        private BillingTiming billingTiming = BillingTiming.PREPAID;
        private BillingCycle rentBillingCycle = BillingCycle.MONTHLY;
        private LocalDate startDate = LocalDate.of(2026, 6, 1);
        private LocalDate endDate;
        private boolean endDateSpecified;
        private ContractType contractType;
        private Boolean notifyEnabled = true;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
        private LocalDateTime deletedAt;

        private Builder() {}

        public Builder tenantId(Long tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder propertyId(Long propertyId) {
            this.propertyId = propertyId;
            return this;
        }

        public Builder roomId(Long roomId) {
            this.roomId = roomId;
            return this;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder phone(String phone) {
            this.phone = phone;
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

        public Builder rentBillingCycle(BillingCycle rentBillingCycle) {
            this.rentBillingCycle = rentBillingCycle;
            return this;
        }

        public Builder startDate(LocalDate startDate) {
            this.startDate = startDate;
            return this;
        }

        public Builder endDate(LocalDate endDate) {
            this.endDate = endDate;
            this.endDateSpecified = true;
            return this;
        }

        public Builder notifyEnabled(Boolean notifyEnabled) {
            this.notifyEnabled = notifyEnabled;
            return this;
        }

        public Builder createdAt(LocalDateTime createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public Builder updatedAt(LocalDateTime updatedAt) {
            this.updatedAt = updatedAt;
            return this;
        }

        public Builder deletedAt(LocalDateTime deletedAt) {
            this.deletedAt = deletedAt;
            return this;
        }

        public Builder contractType(ContractType contractType) {
            this.contractType = contractType;
            return this;
        }

        public Tenant build() {
            Tenant tenant = Tenant.builder()
                    .userId(userId)
                    .propertyId(propertyId)
                    .roomId(roomId)
                    .contractType(contractType)
                    .name(name)
                    .phone(phone)
                    .rentPrice(rentPrice)
                    .maintenanceFee(maintenanceFee)
                    .depositAmount(depositAmount)
                    .paymentDay(paymentDay)
                    .billingTiming(billingTiming)
                    .rentBillingCycle(rentBillingCycle)
                    .startDate(startDate)
                    .endDate(
                            rentBillingCycle == BillingCycle.ONE_TIME && !endDateSpecified
                                    ? startDate.plusYears(1).minusDays(1)
                                    : endDate)
                    .build();
            FixtureReflectionSupport.setField(tenant, "tenantId", tenantId);
            FixtureReflectionSupport.setField(tenant, "notifyEnabled", notifyEnabled);
            FixtureReflectionSupport.setBaseFields(tenant, createdAt, updatedAt, deletedAt);
            return tenant;
        }
    }
}

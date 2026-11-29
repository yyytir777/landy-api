package com.landy.core.fixture;

import java.time.LocalDate;
import java.time.LocalDateTime;

import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.domain.type.PaymentSource;

public final class PaymentFixture {

    private PaymentFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long paymentId;
        private Long userId = 1L;
        private Long tenantId = 10L;
        private LocalDate billingMonth = LocalDate.of(2026, 6, 1);
        private LocalDate paidAt = LocalDate.of(2026, 6, 5);
        private Long amount = 500_000L;
        private Long rentAmount;
        private Long maintenanceAmount;
        private PaymentSource paymentSource = PaymentSource.MANUAL;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
        private LocalDateTime deletedAt;

        private Builder() {}

        public Builder paymentId(Long paymentId) {
            this.paymentId = paymentId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder tenantId(Long tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder billingMonth(LocalDate billingMonth) {
            this.billingMonth = billingMonth;
            return this;
        }

        public Builder paidAt(LocalDate paidAt) {
            this.paidAt = paidAt;
            return this;
        }

        public Builder amount(Long amount) {
            this.amount = amount;
            return this;
        }

        public Builder rentAmount(Long rentAmount) {
            this.rentAmount = rentAmount;
            return this;
        }

        public Builder maintenanceAmount(Long maintenanceAmount) {
            this.maintenanceAmount = maintenanceAmount;
            return this;
        }

        public Builder paymentSource(PaymentSource paymentSource) {
            this.paymentSource = paymentSource;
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

        public Payment build() {
            Long resolvedRentAmount = rentAmount;
            Long resolvedMaintenanceAmount = maintenanceAmount;
            if (rentAmount == null && maintenanceAmount == null) {
                resolvedRentAmount = amount;
                resolvedMaintenanceAmount = 0L;
            }
            Payment payment = Payment.builder()
                    .userId(userId)
                    .tenantId(tenantId)
                    .billingMonth(billingMonth)
                    .paidAt(paidAt)
                    .amount(amount)
                    .rentAmount(resolvedRentAmount)
                    .maintenanceAmount(resolvedMaintenanceAmount)
                    .paymentSource(paymentSource)
                    .build();
            FixtureReflectionSupport.setField(payment, "paymentId", paymentId);
            FixtureReflectionSupport.setBaseFields(payment, createdAt, updatedAt, deletedAt);
            return payment;
        }
    }
}

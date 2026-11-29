package com.landy.core.rental.payment.domain.entity;

import java.time.LocalDate;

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
import com.landy.core.rental.domain.vo.Money;
import com.landy.core.rental.payment.domain.type.PaymentSource;

@Entity
@Table(name = "payments")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Payment extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "payment_id")
    private Long paymentId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "billing_month", nullable = false)
    private LocalDate billingMonth;

    @Column(name = "paid_at", nullable = false)
    private LocalDate paidAt;

    @Column(name = "amount", nullable = false)
    private Long amount;

    @Column(name = "rent_amount", nullable = false)
    private Long rentAmount;

    @Column(name = "maintenance_amount", nullable = false)
    private Long maintenanceAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_source", nullable = false)
    private PaymentSource paymentSource;

    @Builder
    private Payment(
            final Long userId,
            final Long tenantId,
            final LocalDate billingMonth,
            final LocalDate paidAt,
            final Long amount,
            final Long rentAmount,
            final Long maintenanceAmount,
            final PaymentSource paymentSource) {
        this.userId = userId;
        this.tenantId = tenantId;
        this.billingMonth = billingMonth;
        this.paidAt = paidAt;
        this.amount = new Money(amount).won();
        this.rentAmount = new Money(rentAmount).won();
        this.maintenanceAmount = new Money(maintenanceAmount).won();
        this.paymentSource = paymentSource;
    }

    public void update(LocalDate billingMonth, LocalDate paidAt, Long amount, PaymentSource paymentSource) {
        if (billingMonth != null) {
            this.billingMonth = billingMonth;
        }
        if (paidAt != null) {
            this.paidAt = paidAt;
        }
        if (amount != null) {
            this.amount = new Money(amount).won();
        }
        if (paymentSource != null) {
            this.paymentSource = paymentSource;
        }
    }

    public void applyAllocation(Long rentAmount, Long maintenanceAmount) {
        this.rentAmount = new Money(rentAmount).won();
        this.maintenanceAmount = new Money(maintenanceAmount).won();
    }
}

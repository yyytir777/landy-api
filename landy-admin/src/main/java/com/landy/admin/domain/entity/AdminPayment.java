package com.landy.admin.domain.entity;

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

import com.landy.admin.domain.type.AdminPaymentSource;
import com.landy.admin.domain.vo.AdminMoney;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 관리자가 조회하고 계약서 등록의 초기 납부 이력으로 적재하는 payments 행이다. 관리자는 납부를 고치거나 지우지 않는다.
 *
 * <p>사용자 경로가 같은 행을 원장으로 합산하므로 금액은 같은 상한으로 검증하고 임대료·관리비 배분을 함께 저장한다. 같은 테이블을
 * 매핑하는 core 엔티티와 테스트 H2 스키마를 함께 만들고 운영은 스키마를 검증만 하므로 컬럼 정의는 core 매핑과 같게 둔다.
 */
@Entity(name = "AdminPayment")
@Table(name = "payments")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminPayment extends AdminBaseEntity {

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
    private AdminPaymentSource paymentSource;

    @Builder
    private AdminPayment(
            final Long userId,
            final Long tenantId,
            final LocalDate billingMonth,
            final LocalDate paidAt,
            final Long amount,
            final Long rentAmount,
            final Long maintenanceAmount,
            final AdminPaymentSource paymentSource) {
        this.userId = userId;
        this.tenantId = tenantId;
        this.billingMonth = billingMonth;
        this.paidAt = paidAt;
        this.amount = new AdminMoney(amount).won();
        this.rentAmount = new AdminMoney(rentAmount).won();
        this.maintenanceAmount = new AdminMoney(maintenanceAmount).won();
        this.paymentSource = paymentSource;
    }
}

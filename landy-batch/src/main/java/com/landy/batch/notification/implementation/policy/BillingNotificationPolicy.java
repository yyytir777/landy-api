package com.landy.batch.notification.implementation.policy;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.type.NotificationType;
import com.landy.core.rental.billing.domain.BillingPolicyTimeline;
import com.landy.core.rental.billing.domain.BillingRule;
import com.landy.core.rental.billing.domain.BillingTerms;
import com.landy.core.rental.payment.application.calculation.OutstandingCalculation;
import com.landy.core.rental.payment.application.calculation.OutstandingInstallment;
import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.core.rental.payment.application.calculation.PaymentRuleEngine;
import com.landy.core.rental.tenant.domain.type.ChargeLine;

/**
 * 납부일·미납·계약 만료·계약 시작 알림을 결정한다. 계약 유형과 무관하게 같은 날짜 규칙을 쓴다.
 *
 * <p>일일 예약 알림 Job만 판단하므로 batch가 소유한다. 계약 시작·만료의 사전 일수·개월 수는 core 발송 단계도
 * 유효 발송일 계산에 쓰므로 {@link Notification}의 같은 상수를 함께 본다.
 */
@Component
@RequiredArgsConstructor
public class BillingNotificationPolicy {

    private static final int CONTRACT_EXPIRY_REMINDER_MONTHS = Notification.CONTRACT_EXPIRY_REMINDER_MONTHS;

    private final PaymentRuleEngine paymentRuleEngine;

    /** 사용자·계약 알림 설정과 기준일의 청구 상태로 생성할 알림을 결정한다. 납부일·가장 오래된 미납·계약 만료를 평가하며 저장이나 발송은 수행하지 않는다. */
    public List<BillingNotificationDecision> decide(BillingNotificationContext context, LocalDate today) {
        if (!context.contractNotifyEnabled()) {
            return List.of();
        }
        List<BillingNotificationDecision> decisions = new ArrayList<>();
        if (context.dueEnabled() && hasUnpaidDueBilling(context.account(), today)) {
            decisions.add(new BillingNotificationDecision(
                    NotificationType.DUE, today, 0, "납부일 알림", context.displayLabel() + "의 납부일이에요."));
        }
        if (context.overdueEnabled()) {
            Optional<OutstandingInstallment> oldestInstallment = oldestOutstanding(context.account(), today);
            oldestInstallment.ifPresent(oldest -> {
                int days = Math.toIntExact(ChronoUnit.DAYS.between(oldest.dueDate(), today));
                String notificationContent = overdueContent(context, days);
                decisions.add(new BillingNotificationDecision(
                        NotificationType.OVERDUE, oldest.dueDate(), days, "미납 알림", notificationContent));
            });
        }
        LocalDate endDate = context.account().contract().endDate();
        if (context.contractExpiryEnabled()
                && endDate != null
                && endDate.minusMonths(CONTRACT_EXPIRY_REMINDER_MONTHS).isEqual(today)
                && context.account().contract().contains(today)) {
            decisions.add(new BillingNotificationDecision(
                    NotificationType.CONTRACT_EXPIRING,
                    endDate,
                    null,
                    "계약 만료 알림",
                    context.displayLabel() + "의 계약 만료까지 3개월 남았어요."));
        }
        LocalDate startDate = context.account().contract().startDate();
        // 시작 3일 전은 계약기간 밖이다. 납부 여부나 계약기간 내 조건을 적용하지 않는다.
        if (context.contractStartEnabled()
                && startDate
                        .minusDays(Notification.CONTRACT_START_REMINDER_DAYS)
                        .isEqual(today)) {
            String title = switch (context.contractType()) {
                case ROOM -> "입주 예정 알림";
                case PARKING -> "주차 이용 시작 알림";
                case COMMERCIAL, OTHERS -> "계약 시작 알림";
            };
            String milestone = switch (context.contractType()) {
                case ROOM -> "입주";
                case PARKING -> "이용 시작";
                case COMMERCIAL, OTHERS -> "계약 시작";
            };
            decisions.add(new BillingNotificationDecision(
                    NotificationType.CONTRACT_STARTING,
                    startDate,
                    null,
                    title,
                    context.displayLabel() + "의 " + milestone + "까지 3일 남았어요."));
        }
        return List.copyOf(decisions);
    }

    /** 선불과 후불의 실제 납부일을 모두 찾기 위해 기준일의 당월·직전 귀속월을 후보로 검사한다. */
    private boolean hasUnpaidDueBilling(PaymentAccountSnapshot account, LocalDate today) {
        YearMonth dueMonth = YearMonth.from(today);
        return isUnpaidDueBilling(account, dueMonth, today)
                || isUnpaidDueBilling(account, dueMonth.minusMonths(1), today);
    }

    /** 해당 귀속월의 납부일이 오늘이고 청구액이 남아 있을 때만 납부일 알림 대상으로 판단한다. 청구가 없는 달은 제외한다. */
    private boolean isUnpaidDueBilling(PaymentAccountSnapshot account, YearMonth billingMonth, LocalDate today) {
        BillingTerms terms = effectiveTerms(account, billingMonth);
        LocalDate dueDate = BillingRule.calculateDueDate(account.contract(), terms, billingMonth);
        if (!today.equals(dueDate)) {
            return false;
        }
        List<ChargeLine> chargeLines = BillingRule.billableChargeLines(account.contract(), terms, billingMonth);
        long totalCharge = chargeLines.stream().mapToLong(line -> line.amount()).sum();
        if (totalCharge == 0L) {
            return false;
        }
        long paidAmount = account.payments().containsKey(billingMonth)
                ? account.payments().get(billingMonth).amount()
                : 0L;
        return paidAmount < totalCharge;
    }

    /** 기준일까지 미납된 회차 중 가장 오래된 것을 골라 여러 미납 월이 있어도 대표 미납 알림을 하나로 만들게 한다. */
    private Optional<OutstandingInstallment> oldestOutstanding(PaymentAccountSnapshot account, LocalDate today) {
        OutstandingCalculation calculation =
                paymentRuleEngine.calculateOutstanding(account, today, YearMonth.from(today));
        return calculation.installments().stream().findFirst();
    }

    /** 귀속월에 유효한 청구 조건을 찾고 이전 이력이 없으면 가장 오래된 조건을 사용해 납부일 판정을 계속한다. */
    private BillingTerms effectiveTerms(PaymentAccountSnapshot account, YearMonth billingMonth) {
        return BillingPolicyTimeline.findEffective(account.policies(), billingMonth)
                .orElseGet(() -> account.policies().stream()
                        .min(Comparator.comparing(policy -> policy.effectiveFromMonth()))
                        .orElseThrow(() -> new IllegalStateException("청구 정책이 없습니다."))
                        .terms());
    }

    /** 연체 첫날의 기존 안내 문구를 유지하고 이후에는 실제 경과일을 포함해 반복 알림의 맥락을 제공한다. */
    private String overdueContent(BillingNotificationContext context, int daysAfterDueDate) {
        if (daysAfterDueDate > 1) {
            return context.displayLabel() + "의 " + context.chargeLabel() + "가 " + daysAfterDueDate + "일째 미납이에요.";
        }
        return context.displayLabel() + "의 " + context.chargeLabel() + "가 미납이에요.";
    }
}

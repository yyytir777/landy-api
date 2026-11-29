package com.landy.admin.domain.billing;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.landy.admin.domain.type.AdminPaymentSource;

/**
 * 계약 등록 시 이미 납부일이 지난 회차를 당시 청구 조건의 전액으로 초기화한다.
 *
 * <p>관리자가 계약서로 등록한 임차인의 초기 납부를 사용자 경로가 직접 등록한 계약과 같은 행으로 만들어야 미납·청구 이력이 같게 보인다.
 * 저장된 납부가 없는 등록 직후에만 쓰므로 기록된 납부는 받지 않는다. 같은 입력에서 사용자 경로와 같은 초안을 내는지는 core 데이터
 * 계약 테스트의 시나리오 대조가 지킨다.
 */
public final class AdminInitialPaymentHistory {

    private AdminInitialPaymentHistory() {}

    /**
     * 계약 시작월과 기준일로부터 최대 보관 개월 수 중 늦은 월부터 기준월까지 훑는다. 납부 예정일이 기준일 당일이거나 이후인 회차,
     * 청구 라인이 없거나 합계가 0원인 회차는 남기지 않는다.
     */
    public static List<AdminPaymentDraft> calculate(
            AdminBillingContractPeriod contract,
            List<AdminEffectiveBillingTerms> policies,
            LocalDate today,
            int maxMonths) {
        if (maxMonths <= 0) {
            return List.of();
        }
        YearMonth currentMonth = YearMonth.from(today);
        YearMonth firstMonth = laterOf(contract.anchorMonth(), currentMonth.minusMonths(maxMonths - 1L));
        List<AdminPaymentDraft> drafts = new ArrayList<>();
        for (YearMonth month = firstMonth; !month.isAfter(currentMonth); month = month.plusMonths(1)) {
            AdminBillingTerms terms = terms(policies, month);
            LocalDate dueDate = AdminBillingRule.calculateDueDate(contract, terms, month);
            List<AdminChargeLine> chargeLines = AdminBillingRule.billableChargeLines(contract, terms, month);
            if (!dueDate.isBefore(today) || chargeLines.isEmpty()) {
                continue;
            }
            long amount =
                    chargeLines.stream().mapToLong(AdminChargeLine::amount).sum();
            if (amount == 0L) {
                continue;
            }
            AdminPaymentAllocation allocation = AdminPaymentAllocation.allocate(amount, chargeLines);
            drafts.add(new AdminPaymentDraft(
                    month,
                    dueDate,
                    amount,
                    allocation.rentAmount(),
                    allocation.maintenanceAmount(),
                    AdminPaymentSource.INITIALIZED));
        }
        return List.copyOf(drafts);
    }

    /** 귀속월의 유효 청구 조건을 고르고, 그보다 이른 이력이 없으면 가장 오래된 조건으로 계산을 이어간다. */
    private static AdminBillingTerms terms(List<AdminEffectiveBillingTerms> policies, YearMonth month) {
        return AdminBillingPolicyTimeline.findEffective(policies, month)
                .orElseGet(() -> policies.stream()
                        .min(Comparator.comparing(AdminEffectiveBillingTerms::effectiveFromMonth))
                        .orElseThrow(() -> new IllegalStateException("청구 정책이 없습니다."))
                        .terms());
    }

    private static YearMonth laterOf(YearMonth first, YearMonth second) {
        return first.isAfter(second) ? first : second;
    }
}

package com.landy.core.rental.tenant.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.billing.domain.BillingPolicyTimeline;
import com.landy.core.rental.billing.domain.BillingSettlement;
import com.landy.core.rental.payment.application.calculation.PaymentAccountSnapshot;
import com.landy.core.rental.tenant.application.readmodel.TenantBillingHistoryData;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingRow;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingSummary;

/**
 * 현재 또는 다음 귀속월까지의 청구 회차와 실제 납부를 결합해 임차인의 월별 수납 목록을 조회한다.
 *
 * <p>행은 저장된 Payment가 아닌 임차인·귀속월로 식별한다. 납부를 취소해도 청구 행은 남으며,
 * 미래 선납과 현재 청구가 없는 과거 납부는 실제 기록이 있는 동안 목록에 보존한다.
 */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TenantBillingHistoryReader {

    private static final int MAX_PAGE_SIZE = 100;

    private final TenantRepository tenantRepository;
    private final TenantBillingDataLoader tenantBillingDataLoader;
    private final Clock clock;

    /**
     * 서울 기준 요청 시각을 한 번 고정하고, 정책·납부를 일괄 조회한다. Payment 페이지를 먼저 자르면
     * 납부 없는 달이 빠지므로 청구 회차와 실제 납부를 결합한 뒤 페이지를 나눈다.
     */
    public TenantBillingListResponse getBillings(
            Long userId, Long tenantId, PageQuery pageQuery, boolean includeNextMonth) {
        Tenant tenant = getAccessibleTenant(userId, tenantId);
        LocalDateTime calculatedAt = LocalDateTime.now(clock);
        TenantBillingHistoryData billingHistory = tenantBillingDataLoader.loadHistory(userId, tenant);
        int size = Math.min(pageQuery.size(), MAX_PAGE_SIZE);
        long offset = new PageQuery(pageQuery.pageIndex(), size).offset();

        YearMonth throughMonth = YearMonth.from(calculatedAt).plusMonths(includeNextMonth ? 1 : 0);
        List<TenantBillingRow> rows = candidateMonths(billingHistory, throughMonth).stream()
                .map(month -> toRow(billingHistory, month, calculatedAt.toLocalDate()))
                .filter(row -> row.billing() != null
                        || (row.payment() != null && row.payment().amount() > 0L))
                .toList();

        int billingFrom = (int) Math.min(offset, rows.size());
        int billingTo = Math.min(billingFrom + size, rows.size());
        return new TenantBillingListResponse(
                tenantId,
                calculatedAt,
                rows.subList(billingFrom, billingTo),
                pageQuery.pageIndex() + 1,
                size,
                billingTo < rows.size());
    }

    /** 활성 임차인의 소유권을 검증해 회차별 금액 이력이 타인에게 노출되지 않게 한다. */
    private Tenant getAccessibleTenant(Long userId, Long tenantId) {
        Tenant tenant = tenantRepository
                .findByTenantIdAndDeletedAtIsNull(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }
        return tenant;
    }

    /** 계약 시작부터 조회 상한 또는 종료월까지의 회차에 실제 양수 납부가 있는 월을 더한다. 계약 범위 밖의 저장된 납부도 이력에서 누락하지 않는다. */
    private Set<YearMonth> candidateMonths(TenantBillingHistoryData billingHistory, YearMonth throughMonth) {
        Set<YearMonth> months = new TreeSet<>(Comparator.reverseOrder());
        billingHistory.payments().values().stream()
                .filter(payment -> payment.amount() > 0L)
                .map(PaymentResponse::billingMonth)
                .forEach(months::add);
        LocalDate endDate = billingHistory.account().contract().endDate();
        YearMonth lastMonth = endDate != null && YearMonth.from(endDate).isBefore(throughMonth)
                ? YearMonth.from(endDate)
                : throughMonth;
        for (YearMonth month = billingHistory.account().contract().anchorMonth();
                !month.isAfter(lastMonth);
                month = month.plusMonths(1)) {
            months.add(month);
            if (month.equals(lastMonth)) {
                break;
            }
        }
        return months;
    }

    /** 청구 정책이 없거나 청구액이 0인 달은 실제 납부만 붙인다. 회차 판정은 다른 화면과 같은 공통 규칙을 쓴다. */
    private TenantBillingRow toRow(TenantBillingHistoryData billingHistory, YearMonth month, LocalDate today) {
        PaymentAccountSnapshot account = billingHistory.account();
        PaymentResponse payment = billingHistory.payments().get(month);
        long recordedAmount = payment == null ? 0L : payment.amount();
        return BillingPolicyTimeline.findEffective(account.policies(), month)
                .map(terms ->
                        BillingSettlement.of(account.contract(), account.policies(), month, recordedAmount, today))
                .filter(BillingSettlement::isBillable)
                .map(settlement -> {
                    TenantBillingSummary billingSummary = TenantResponseMapper.toTenantBillingSummary(settlement);
                    return TenantBillingRow.of(month, billingSummary, payment);
                })
                .orElseGet(() -> TenantBillingRow.of(month, null, payment));
    }
}

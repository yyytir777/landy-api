package com.landy.core.rental.payment.implementation;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.payment.application.dto.PaymentListResponse;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
/** 납부 내역 조회 전용(read-only): 저장된 임대료·관리비 배분을 응답으로 변환한다. */
public class PaymentReader {

    private static final Sort PAYMENT_SORT = Sort.by(Sort.Direction.DESC, "billingMonth", "paymentId");
    private static final int MAX_PAGE_SIZE = 100;

    private final PaymentRepository paymentRepository;
    private final TenantRepository tenantRepository;

    /** 조회 기간과 임차인 접근 권한을 확인한 뒤 본인 납부 내역을 페이지 응답으로 만든다. 임차인 조건이 없으면 사용자 전체 내역을 읽는다. */
    public PaymentListResponse getPayments(
            Long userId, Long tenantId, YearMonth from, YearMonth to, PageQuery pageQuery) {
        validateDateRange(from, to);
        LocalDate fromBillingMonth = toNullableBillingMonthDate(from);
        LocalDate toBillingMonth = toNullableBillingMonthDate(to);
        Pageable paymentPageable = toPaymentPageable(pageQuery);

        Slice<Payment> paymentSlice;
        if (tenantId != null) {
            validateAccessibleTenant(userId, tenantId);
            paymentSlice = paymentRepository.findSliceByUserIdAndTenantId(
                    userId, tenantId, fromBillingMonth, toBillingMonth, paymentPageable);
        } else {
            paymentSlice =
                    paymentRepository.findSliceByUserId(userId, fromBillingMonth, toBillingMonth, paymentPageable);
        }
        return PaymentResponseMapper.toPaymentListResponse(paymentSlice);
    }

    /** 임차인 필터가 타인의 계약을 가리키지 않는지 확인해 납부 목록 조회에도 동일한 소유권 경계를 적용한다. */
    private Tenant validateAccessibleTenant(Long userId, Long tenantId) {
        Tenant tenant = tenantRepository
                .findByTenantIdAndDeletedAtIsNull(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }
        return tenant;
    }

    /** 시작 귀속월보다 종료 귀속월이 앞선 요청을 거부해 잘못된 기간이 빈 조회 결과로 숨겨지지 않게 한다. */
    private void validateDateRange(YearMonth from, YearMonth to) {
        if (from != null && to != null && to.isBefore(from)) {
            throw BusinessException.of(ErrorCode.PAYMENT_DATE_RANGE_INVALID);
        }
    }

    /** 선택적 월 조건을 DB의 월초 날짜로 변환하되 null은 기간 제한 없음으로 유지한다. */
    private LocalDate toNullableBillingMonthDate(YearMonth billingMonth) {
        return billingMonth == null ? null : billingMonth.atDay(1);
    }

    /** 공용 페이징 입력을 저장소용 요청으로 바꾸고 최대 크기와 납부 목록의 고정 정렬을 적용한다. */
    private Pageable toPaymentPageable(PageQuery pageQuery) {
        int clampedSize = Math.min(pageQuery.size(), MAX_PAGE_SIZE);
        return PageRequest.of(pageQuery.pageIndex(), clampedSize, PAYMENT_SORT);
    }
}

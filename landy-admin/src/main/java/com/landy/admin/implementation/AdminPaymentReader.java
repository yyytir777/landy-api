package com.landy.admin.implementation;

import java.time.LocalDate;
import java.util.Set;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminPayment;
import com.landy.admin.domain.type.AdminPaymentSource;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPaymentRepository;

@Component
@RequiredArgsConstructor
public class AdminPaymentReader {

    private final AdminPaymentRepository adminPaymentRepository;

    /** 기존 청구월 조건을 유지하며 정확 ID·건물·실제 납부일 검색을 추가한다. 양쪽 날짜 범위의 역전은 거절한다. */
    public Page<AdminPayment> findPayments(
            Long userId,
            Long tenantId,
            Long paymentId,
            Long propertyId,
            AdminPaymentSource source,
            LocalDate from,
            LocalDate to,
            LocalDate paidFrom,
            LocalDate paidTo,
            Pageable pageable) {
        if ((from != null && to != null && from.isAfter(to))
                || (paidFrom != null && paidTo != null && paidFrom.isAfter(paidTo))) {
            throw AdminException.of(AdminErrorCode.PAYMENT_DATE_RANGE_INVALID);
        }
        Pageable limitedPage = AdminPageSort.normalize(
                pageable,
                Sort.by(Sort.Direction.DESC, "paymentId"),
                Set.of("paymentId", "createdAt", "updatedAt", "paidAt", "billingMonth"));
        return adminPaymentRepository.findAllBySearchFilter(
                userId, tenantId, paymentId, propertyId, source, from, to, paidFrom, paidTo, limitedPage);
    }

    /** 납부 상세 확인에 필요한 삭제되지 않은 기록을 확보하고 누락을 업무 오류로 처리한다. */
    public AdminPayment requireActive(Long paymentId) {
        return adminPaymentRepository
                .findByPaymentIdAndDeletedAtIsNull(paymentId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.PAYMENT_NOT_FOUND));
    }
}

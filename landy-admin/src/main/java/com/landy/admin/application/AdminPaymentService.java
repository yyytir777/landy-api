package com.landy.admin.application;

import java.time.LocalDate;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminPaymentDuplicateResponse;
import com.landy.admin.application.dto.AdminPaymentListResponse;
import com.landy.admin.application.dto.AdminPaymentSummary;
import com.landy.admin.application.readmodel.AdminPaymentIdentity;
import com.landy.admin.domain.entity.AdminPayment;
import com.landy.admin.domain.type.AdminPaymentSource;
import com.landy.admin.implementation.AdminPaymentDuplicateReader;
import com.landy.admin.implementation.AdminPaymentReader;
import com.landy.admin.infra.persistence.AdminPaymentIdentityQueryRepository;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AdminPaymentService {

    private final AdminPaymentReader adminPaymentReader;
    private final AdminPaymentDuplicateReader adminPaymentDuplicateReader;
    private final AdminPaymentIdentityQueryRepository adminPaymentIdentityQueryRepository;

    /** 청구월·납부일·관계 ID로 조회하고 현재 페이지의 표시정보를 일괄 적재한다. */
    public AdminPaymentListResponse getPayments(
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
        Page<AdminPayment> paymentPage = adminPaymentReader.findPayments(
                userId, tenantId, paymentId, propertyId, source, from, to, paidFrom, paidTo, pageable);
        Map<Long, AdminPaymentIdentity> identities = adminPaymentIdentityQueryRepository.findAll(
                paymentPage.stream().map(AdminPayment::getPaymentId).toList());
        Page<AdminPaymentSummary> paymentSummaries =
                paymentPage.map(payment -> AdminPaymentSummary.from(payment, identities.get(payment.getPaymentId())));
        return AdminPaymentListResponse.from(paymentSummaries);
    }

    /** 같은 임차인과 청구월에 여러 납부가 기록된 묶음을 찾아 운영자가 중복 여부를 검토하게 한다. */
    public AdminPaymentDuplicateResponse getDuplicates(Long tenantId, Pageable pageable) {
        return adminPaymentDuplicateReader.readDuplicateGroups(tenantId, pageable);
    }

    /** 삭제되지 않은 납부 한 건의 내용을 제공하며 존재하지 않는 기록은 납부 없음 오류로 처리한다. */
    public AdminPaymentSummary getPaymentDetail(Long paymentId) {
        AdminPayment payment = adminPaymentReader.requireActive(paymentId);
        return AdminPaymentSummary.from(payment);
    }
}

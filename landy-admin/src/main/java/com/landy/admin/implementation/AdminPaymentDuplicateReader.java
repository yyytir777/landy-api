package com.landy.admin.implementation;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminPaymentDuplicateGroup;
import com.landy.admin.application.dto.AdminPaymentDuplicateResponse;
import com.landy.admin.application.readmodel.AdminPaymentDuplicateIdentity;
import com.landy.admin.application.readmodel.AdminPaymentDuplicateKey;
import com.landy.admin.infra.persistence.AdminPaymentIdentityQueryRepository;
import com.landy.admin.infra.persistence.AdminPaymentRepository;

@Component
@RequiredArgsConstructor
public class AdminPaymentDuplicateReader {

    private static final Sort DUPLICATE_SORT = Sort.by(Sort.Order.desc("billingMonth"), Sort.Order.desc("tenantId"));

    private final AdminPaymentRepository adminPaymentRepository;
    private final AdminPaymentIdentityQueryRepository adminPaymentIdentityQueryRepository;

    /**
     * 동일 임차인·청구월에 삭제되지 않은 납부가 둘 이상인 묶음과 해당 납부 ID들을 제공한다. 청구월 최신순으로 최대 100묶음씩
     * 조회하며 전체 건수는 묶음 조회의 페이지 결과를 그대로 쓴다.
     */
    public AdminPaymentDuplicateResponse readDuplicateGroups(Long tenantId, Pageable pageable) {
        Pageable pageRequest = AdminPageSort.normalize(pageable, DUPLICATE_SORT, Set.of("billingMonth", "tenantId"));
        Page<Object[]> groups = adminPaymentRepository.findDuplicateGroups(tenantId, pageRequest);
        List<AdminPaymentDuplicateKey> keys = groups.stream()
                .map(row -> new AdminPaymentDuplicateKey((Long) row[0], (LocalDate) row[1]))
                .toList();
        Map<AdminPaymentDuplicateKey, AdminPaymentDuplicateIdentity> identities =
                adminPaymentIdentityQueryRepository.findDuplicateGroups(keys);
        List<AdminPaymentDuplicateGroup> duplicateGroups = groups.getContent().stream()
                .map(row -> {
                    Long duplicateTenantId = (Long) row[0];
                    LocalDate billingMonth = (LocalDate) row[1];
                    long paymentCount = (Long) row[2];
                    AdminPaymentDuplicateIdentity identity =
                            identities.get(new AdminPaymentDuplicateKey(duplicateTenantId, billingMonth));
                    if (identity == null)
                        return new AdminPaymentDuplicateGroup(duplicateTenantId, billingMonth, paymentCount, List.of());
                    return new AdminPaymentDuplicateGroup(
                            duplicateTenantId,
                            billingMonth,
                            paymentCount,
                            identity.paymentIds(),
                            identity.tenantName(),
                            identity.roomNumber(),
                            identity.propertyId(),
                            identity.propertyName(),
                            identity.userId(),
                            identity.userEmail());
                })
                .toList();
        return new AdminPaymentDuplicateResponse(
                duplicateGroups, groups.getNumber(), groups.getSize(), groups.getTotalElements());
    }
}

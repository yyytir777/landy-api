package com.landy.admin.application.dto;

import java.time.LocalDate;

/** null인 조건으로는 거르지 않는다. */
public record AdminContractDocumentSearchCriteria(
        Long userId,
        Long propertyId,
        Long tenantId,
        String documentStatus,
        LocalDate createdFrom,
        LocalDate createdTo,
        LocalDate updatedFrom,
        LocalDate updatedTo) {
    public static final AdminContractDocumentSearchCriteria EMPTY =
            new AdminContractDocumentSearchCriteria(null, null, null, null, null, null, null, null);

    public boolean isEmpty() {
        return userId == null
                && propertyId == null
                && tenantId == null
                && documentStatus == null
                && createdFrom == null
                && createdTo == null
                && updatedFrom == null
                && updatedTo == null;
    }
}

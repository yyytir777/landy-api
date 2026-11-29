package com.landy.admin.application.dto;

import java.time.LocalDate;

/** null인 조건으로는 거르지 않는다. */
public record AdminNotificationSearchCriteria(
        Long notificationId,
        Long tenantId,
        String keyword,
        LocalDate createdFrom,
        LocalDate createdTo,
        LocalDate targetFrom,
        LocalDate targetTo) {
    public static final AdminNotificationSearchCriteria EMPTY =
            new AdminNotificationSearchCriteria(null, null, null, null, null, null, null);

    public boolean isEmpty() {
        return notificationId == null
                && tenantId == null
                && keyword == null
                && createdFrom == null
                && createdTo == null
                && targetFrom == null
                && targetTo == null;
    }
}

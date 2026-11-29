package com.landy.admin.application.dto;

import java.time.LocalDate;

/** null인 조건으로는 거르지 않는다. */
public record AdminOutboxSearchCriteria(
        Long notificationId,
        Long fcmTokenId,
        LocalDate lastAttemptedFrom,
        LocalDate lastAttemptedTo,
        LocalDate sentFrom,
        LocalDate sentTo) {
    public static final AdminOutboxSearchCriteria EMPTY =
            new AdminOutboxSearchCriteria(null, null, null, null, null, null);

    public boolean isEmpty() {
        return notificationId == null
                && fcmTokenId == null
                && lastAttemptedFrom == null
                && lastAttemptedTo == null
                && sentFrom == null
                && sentTo == null;
    }
}

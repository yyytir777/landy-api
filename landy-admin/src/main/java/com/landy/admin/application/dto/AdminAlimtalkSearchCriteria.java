package com.landy.admin.application.dto;

import java.time.LocalDate;

/** null인 조건으로는 거르지 않는다. */
public record AdminAlimtalkSearchCriteria(
        Long alimtalkId, String messageId, LocalDate requestedFrom, LocalDate requestedTo) {
    public static final AdminAlimtalkSearchCriteria EMPTY = new AdminAlimtalkSearchCriteria(null, null, null, null);

    public boolean isEmpty() {
        return alimtalkId == null && messageId == null && requestedFrom == null && requestedTo == null;
    }
}

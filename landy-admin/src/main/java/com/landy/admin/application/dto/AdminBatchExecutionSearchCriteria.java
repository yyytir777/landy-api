package com.landy.admin.application.dto;

import java.time.LocalDate;

/** null인 조건으로는 거르지 않는다. */
public record AdminBatchExecutionSearchCriteria(Long executionId, LocalDate startedFrom, LocalDate startedTo) {
    public static final AdminBatchExecutionSearchCriteria EMPTY =
            new AdminBatchExecutionSearchCriteria(null, null, null);

    public boolean isEmpty() {
        return executionId == null && startedFrom == null && startedTo == null;
    }
}

package com.landy.usecases.maintenance.application.dto;

public record MaintenanceCounts(
        int targetCount,
        int receivedCount,
        int pricedQuoteCount,
        int declinedCount,
        int pendingCount,
        int pendingDispatchCount,
        int waitingCount,
        int delayedCount,
        int rejectedCount) {

    public static MaintenanceCounts of(
            int targetCount,
            int receivedCount,
            int pricedQuoteCount,
            int declinedCount,
            int pendingCount,
            int pendingDispatchCount,
            int waitingCount,
            int delayedCount,
            int rejectedCount) {
        return new MaintenanceCounts(
                targetCount,
                receivedCount,
                pricedQuoteCount,
                declinedCount,
                pendingCount,
                pendingDispatchCount,
                waitingCount,
                delayedCount,
                rejectedCount);
    }
}

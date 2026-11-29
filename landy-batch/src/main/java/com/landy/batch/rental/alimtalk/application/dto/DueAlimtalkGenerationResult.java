package com.landy.batch.rental.alimtalk.application.dto;

/** 사용자 한 명의 outbox 생성 결과다. 외부 발송 결과는 후속 Step에서 별도로 집계한다. */
public record DueAlimtalkGenerationResult(long created, long recordFailures, long skipped) {

    public static DueAlimtalkGenerationResult empty() {
        return new DueAlimtalkGenerationResult(0, 0, 0);
    }

    public static DueAlimtalkGenerationResult createdCandidate() {
        return new DueAlimtalkGenerationResult(1, 0, 0);
    }

    public static DueAlimtalkGenerationResult skippedCandidate() {
        return new DueAlimtalkGenerationResult(0, 0, 1);
    }

    /** 발송 자격이 사용자 단위로 사라져 후보 전체를 건너뛴 경우다. */
    public static DueAlimtalkGenerationResult skippedCandidates(long count) {
        return new DueAlimtalkGenerationResult(0, 0, count);
    }

    public static DueAlimtalkGenerationResult recordFailure() {
        return new DueAlimtalkGenerationResult(0, 1, 0);
    }

    public boolean hasFailures() {
        return recordFailures > 0;
    }

    public DueAlimtalkGenerationResult plus(DueAlimtalkGenerationResult other) {
        return new DueAlimtalkGenerationResult(
                created + other.created, recordFailures + other.recordFailures, skipped + other.skipped);
    }
}

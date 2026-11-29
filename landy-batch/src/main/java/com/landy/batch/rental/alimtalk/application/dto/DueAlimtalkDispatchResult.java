package com.landy.batch.rental.alimtalk.application.dto;

/**
 * 저장된 납부일 알림톡 outbox의 발송 결과다. processed에는 발송 자격이 사라져 건너뛴 건도 포함한다.
 *
 * <p>"아직 남은 건이 있는가"는 여기 담지 않는다. 08:20에 남은 READY는 08:30 재시작이 처리하라고 둔 것이라,
 * 그걸 08:20 시점에 실패로 세면 스스로 낫는 일로 운영 알림이 나간다. 잔여 판정은 마감(08:55)이 지난 뒤
 * 일일 발송 점검 Job이 한 번만 한다.
 */
public record DueAlimtalkDispatchResult(long processed, long accepted, long failed, long skipped) {

    public static DueAlimtalkDispatchResult empty() {
        return new DueAlimtalkDispatchResult(0, 0, 0, 0);
    }

    public boolean hasFailures() {
        return failed > 0;
    }

    public DueAlimtalkDispatchResult plus(DueAlimtalkDispatchResult other) {
        return new DueAlimtalkDispatchResult(
                processed + other.processed, accepted + other.accepted, failed + other.failed, skipped + other.skipped);
    }
}

package com.landy.admin.application.dto;

/**
 * 관리자 발송 집계다. 사용자 경로의 발송 집계와 같은 의미로 센다.
 *
 * <p>{@code alreadyClaimed}는 이 요청이 도착하기 전에 다른 발송 경로(일일 알림 Job의 발송 Step, 사용자 경로의 즉시 발송,
 * 관리자 수동 dispatch)가 먼저 선점한 건수다. 발송이 누락된 것이 아니라 다른 경로가 이미 보내는 중이라, 대상이 없어 아무것도
 * 못 보낸 경우와 구분해야 재발송으로 인한 중복 발송을 막을 수 있다.
 */
public record AdminDispatchResult(int sent, int failed, int skipped, int alreadyClaimed) {

    private static final AdminDispatchResult EMPTY = new AdminDispatchResult(0, 0, 0, 0);

    public static AdminDispatchResult empty() {
        return EMPTY;
    }

    public static AdminDispatchResult oneSkipped() {
        return new AdminDispatchResult(0, 0, 1, 0);
    }

    public static AdminDispatchResult failures(int count) {
        return new AdminDispatchResult(0, count, 0, 0);
    }

    public static AdminDispatchResult oneAlreadyClaimed() {
        return new AdminDispatchResult(0, 0, 0, 1);
    }

    /** 단계별·묶음별 집계를 누적한다. 선점 단계의 건너뜀과 발송 단계의 결과가 한 응답으로 합쳐진다. */
    public AdminDispatchResult plus(AdminDispatchResult other) {
        return new AdminDispatchResult(
                sent + other.sent(),
                failed + other.failed(),
                skipped + other.skipped(),
                alreadyClaimed + other.alreadyClaimed());
    }
}

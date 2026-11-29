package com.landy.batch.maintenance.implementation.dto;

/** 한 페이지의 시도 결과와 다음 ID 커서를 전달한다. 재실행으로 변경할 내용이 없는 항목도 성공에 포함한다. */
public record MaintenanceSweepResult(long lastId, int attempted, int succeeded, int failed, boolean hasMore) {

    /** 실패한 항목까지 지난 커서와 남은 후보 여부를 함께 전달해 호출자가 실행 상한과 재시도를 결정하게 한다. */
    public static MaintenanceSweepResult of(long lastId, int attempted, int succeeded, int failed, boolean hasMore) {
        return new MaintenanceSweepResult(lastId, attempted, succeeded, failed, hasMore);
    }
}

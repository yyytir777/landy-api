package com.landy.admin.domain.vo;

/**
 * 관리자가 쓰는 임대 금액이다. 사용자 경로의 원화 금액과 같은 범위를 지켜야 사용자 화면의 합계가 깨지지 않는다.
 *
 * <p>관리자가 쓴 계약 금액·초기 납부는 사용자 경로가 {@code Math.addExact}로 합산하므로 상한을 넘는 값이 한 건이라도 저장되면 그
 * 사용자의 목록·요약 전체가 500이 된다. 요청 DTO는 {@code @Max(AdminMoney.MAX_WON)}으로, 엔티티는 상태를 바꾸는 진입점에서 이
 * 타입으로 같은 범위를 검증한다. 범위와 예외 타입은 core와 같아야 하므로 core 데이터 계약 테스트가 대조한다.
 */
public record AdminMoney(long won) {

    /** 1,000억 원. 사용자 경로의 상한과 같다. */
    public static final long MAX_WON = 100_000_000_000L;

    public AdminMoney {
        if (won < 0L || won > MAX_WON) {
            throw new IllegalArgumentException("금액은 0 이상 %d 이하여야 합니다: %d".formatted(MAX_WON, won));
        }
    }
}

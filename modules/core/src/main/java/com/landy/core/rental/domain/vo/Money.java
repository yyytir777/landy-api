package com.landy.core.rental.domain.vo;

/**
 * 원화 금액. 임대 context의 모든 금액이 같은 범위를 공유한다.
 *
 * <p>합계는 {@code Math.addExact}로 누적하므로 상한 없는 금액이 저장되면 조회·집계가 오버플로로 500이 된다.
 * 목록·요약은 저장된 행을 모두 더하기 때문에 잘못된 한 건이 그 사용자의 화면 전체를 막고, 목록이 죽으면
 * 지울 대상의 ID조차 알 수 없어 스스로 복구할 수 없다.
 *
 * <p>요청 DTO는 {@code @Max(Money.MAX_WON)}으로 어느 필드가 틀렸는지 로그에 남기고, 도메인은 상태를 바꾸는
 * 진입점에서 이 타입을 거쳐 우회 저장을 막는다. 엔티티 컬럼은 {@code long}으로 두고 {@code @Embeddable}로
 * 매핑하지 않는다. Hibernate는 embeddable record를 읽을 때도 생성자를 호출하므로, 상한 없이 저장된 과거 행이
 * 하나라도 있으면 그 행의 조회가 깨진다. 쓰기만 막고 읽기는 관대한 편이 안전하다.
 */
public record Money(long won) {

    /** 1,000억 원. 정상 입력보다 자릿수가 5 커서 0을 더 친 오타를 막고, 합계는 922만 건까지 여유가 있다. */
    public static final long MAX_WON = 100_000_000_000L;

    public Money {
        if (won < 0L || won > MAX_WON) {
            throw new IllegalArgumentException("금액은 0 이상 %d 이하여야 합니다: %d".formatted(MAX_WON, won));
        }
    }
}

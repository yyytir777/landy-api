package com.landy.core.rental.alimtalk.domain.type;

/**
 * 발송이 무엇 때문에 시작됐는지다.
 *
 * <p>현재는 유형과 1:1이지만(납부일=배치, 미납=임대인 요청) 계기를 유형에서 유추하지 않는다. 어드민이 "자동으로 나간
 * 것"과 "사람이 눌러서 나간 것"을 구분해 봐야 하는데, 나중에 유형별 발송 경로가 늘면 그 추론이 바로 깨진다.
 */
public enum AlimtalkTrigger {

    /** 배치가 보냈다. */
    SCHEDULED,
    /** 임대인이 직접 요청해 보냈다. */
    MANUAL
}

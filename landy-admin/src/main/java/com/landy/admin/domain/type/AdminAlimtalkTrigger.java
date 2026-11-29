package com.landy.admin.domain.type;

/**
 * 발송이 무엇 때문에 시작됐는지다. {@code alimtalks.trigger_source} 저장값이며 상수를 core와 같게 둔다.
 *
 * <p>어드민이 "자동으로 나간 것"과 "사람이 눌러서 나간 것"을 구분해 보는 값이므로 유형에서 유추하지 않는다.
 */
public enum AdminAlimtalkTrigger {
    /** 배치가 보냈다. */
    SCHEDULED,
    /** 임대인이 직접 요청해 보냈다. */
    MANUAL
}

package com.landy.core.rental.alimtalk.application.send;

import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;

/**
 * 공급자 접수 결과다.
 *
 * <p>{@link #unknown()}은 "보냈는지 모른다"는 뜻이며 실패가 아니다. 이 값을 실패로 접어 재발송하면 세입자가 같은
 * 알림톡을 두 번 받고 과금도 두 번 된다.
 */
public record AlimtalkSubmission(AlimtalkStatus status, String messageId, String providerCode) {

    public static AlimtalkSubmission unknown() {
        return new AlimtalkSubmission(AlimtalkStatus.UNKNOWN, null, null);
    }
}

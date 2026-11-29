package com.landy.admin.application.dto;

import com.landy.admin.domain.type.AdminAlimtalkStatus;

/**
 * 공급자 접수 결과다. 사용자 경로의 알림톡 제출과 같은 세 가지로만 나눈다.
 *
 * <p>{@link #unknown()}은 "보냈는지 모른다"는 뜻이며 실패가 아니다. 이 값을 실패로 접어 재발송하면 같은 알림톡이 두 번 나가고
 * 과금도 두 번 된다.
 */
public record AdminAlimtalkSubmission(AdminAlimtalkStatus status, String messageId, String providerCode) {

    public static AdminAlimtalkSubmission unknown() {
        return new AdminAlimtalkSubmission(AdminAlimtalkStatus.UNKNOWN, null, null);
    }
}

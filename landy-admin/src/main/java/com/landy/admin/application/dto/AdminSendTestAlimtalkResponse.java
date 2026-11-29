package com.landy.admin.application.dto;

import com.landy.admin.domain.type.AdminAlimtalkStatus;

/**
 * 테스트 발송 결과다.
 *
 * <p>실제로 과금되는 발송이며 세입자 발송 이력({@code alimtalks})에는 남지 않는다. 수신자가 세입자가 아니라
 * 운영자가 지정한 번호라 그 이력의 축(임대인·세입자·회차)에 들어맞지 않기 때문이다. 건 추적은 {@code messageId}로
 * 공급자 콘솔에서 한다.
 */
public record AdminSendTestAlimtalkResponse(
        AdminAlimtalkStatus status,
        String messageId,
        String providerCode,
        String renderedContent,
        String renderedTitle) {

    public AdminSendTestAlimtalkResponse(
            AdminAlimtalkStatus status, String messageId, String providerCode, String renderedContent) {
        this(status, messageId, providerCode, renderedContent, null);
    }

    public static AdminSendTestAlimtalkResponse of(AdminAlimtalkSubmission submission, String renderedContent) {
        return of(submission, renderedContent, null);
    }

    public static AdminSendTestAlimtalkResponse of(
            AdminAlimtalkSubmission submission, String renderedContent, String renderedTitle) {
        return new AdminSendTestAlimtalkResponse(
                submission.status(), submission.messageId(), submission.providerCode(), renderedContent, renderedTitle);
    }
}

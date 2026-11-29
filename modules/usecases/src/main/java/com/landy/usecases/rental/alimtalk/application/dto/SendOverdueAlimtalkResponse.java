package com.landy.usecases.rental.alimtalk.application.dto;

import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkStatus;

/**
 * 미납 알림톡 발송 요청의 처리 결과다.
 *
 * <p>{@code status}는 요청을 저장했다는 뜻의 {@code READY}다. 실제 제출은 커밋 이후 비동기로 진행되므로 이 응답에
 * 최종 결과가 담기지 않는다. 화면에는 "발송 완료"가 아니라 "발송 요청됨"으로 표기한다.
 *
 * <p>결과는 미리보기의 최근 발송과 어드민 발송 이력에서 확인한다. {@code alimtalkId}는 그 이력 행의 식별자다.
 * 제출 시도(outbox) 식별자가 아니다. 시도는 재시도마다 늘어나지만 이력 한 건은 하나다.
 */
public record SendOverdueAlimtalkResponse(
        Long alimtalkId, ExternalAlimtalkStatus status, String billingMonth, Long amount) {
    public static SendOverdueAlimtalkResponse of(
            Long alimtalkId, ExternalAlimtalkStatus status, String billingMonth, Long amount) {
        return new SendOverdueAlimtalkResponse(alimtalkId, status, billingMonth, amount);
    }
}

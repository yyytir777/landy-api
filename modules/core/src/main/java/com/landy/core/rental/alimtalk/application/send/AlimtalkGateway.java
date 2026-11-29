package com.landy.core.rental.alimtalk.application.send;

/**
 * 알림톡 공급자로 나가는 출력 포트다.
 *
 * <p>구현은 결과가 확실할 때만 {@code SENT} 또는 {@code FAILED}를 돌려주고, 나머지는 전부 {@code UNKNOWN}이다.
 * 한 번의 호출이 POST를 한 번만 보내야 한다. 유료 메시지라 자동 재전송이 곧 이중 발송이다.
 */
public interface AlimtalkGateway {

    /** 자격 증명이 설정돼 있는지다. 미설정이면 발송 API가 503으로 거절한다. */
    boolean isConfigured();

    /**
     * 제출한다. {@code correlationId}는 공급자 응답이 우리 요청의 것인지 대조하는 데만 쓴다. 다른 요청의 접수
     * 결과를 우리 발송의 성공으로 읽으면 실제로 나가지 않은 건이 성공으로 남는다.
     */
    AlimtalkSubmission submit(AlimtalkDispatch dispatch, String correlationId);
}

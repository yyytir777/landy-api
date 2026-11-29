package com.landy.core.notification.implementation.send;

import java.util.List;

import org.springframework.data.util.Pair;

import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.application.dto.PushSendResult;
import com.landy.core.notification.application.dto.TopicSubscriptionResult;

/**
 * 푸시 공급자 SDK를 애플리케이션 계층에서 숨기는 출력 포트다.
 *
 * <p>사용자 경로가 공유하는 outbox 발송과 silent wakeup 토픽 구독만 둔다. 관리자 점검 발송과 silent wakeup 토픽 발송은
 * 각 실행 모듈이 같은 FirebaseMessaging 빈으로 직접 보낸다.
 */
public interface PushGateway {

    /** 토큰마다 다른 내용을 일괄 전송하고 입력 순서에 대응하는 결과를 반환해 outbox별 상태 기록에 사용한다. */
    List<PushSendResult> sendEach(List<Pair<String, PushContent>> tokenToContents);

    /** 여러 기기 토큰을 토픽 발송 대상에 등록하고 구독 실패 여부를 확인할 수 있는 결과를 반환한다. */
    TopicSubscriptionResult subscribeTopic(List<String> tokens, String topic);

    /** 로그아웃·기기 해제 후 토픽 메시지가 계속 전달되지 않도록 기기들의 구독 해제를 요청한다. */
    TopicSubscriptionResult unsubscribeTopic(List<String> tokens, String topic);
}

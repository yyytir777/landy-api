package com.landy.core.notification.infra.fcm;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.springframework.data.util.Pair;
import org.springframework.stereotype.Component;

import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.Notification;
import com.google.firebase.messaging.SendResponse;
import com.google.firebase.messaging.TopicManagementResponse;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.application.dto.PushSendResult;
import com.landy.core.notification.application.dto.TopicSubscriptionResult;
import com.landy.core.notification.implementation.send.PushGateway;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * Firebase Admin SDK를 직접 다루는 FCM 발송 클래스. Firebase 타입(BatchResponse, MessagingErrorCode 등)과
 * 영구 실패 코드 분류는 이 클래스 안에서 종결되고, 밖으로는 PushSendResult 등 결과 타입만 나간다.
 *
 * <p>사용자 경로가 공유하는 outbox 일괄 발송과 silent wakeup 토픽 구독만 맡는다. 관리자 점검 발송은 landy-admin,
 * 날짜별 silent wakeup 토픽 발송은 landy-batch가 같은 {@link FirebaseMessaging} 빈으로 각자 보낸다.
 */
@Component
@RequiredArgsConstructor
public class FcmSender implements PushGateway {

    // setToken의 deprecation 경고는 의도적으로 남겨 둔다. FID는 등록 토큰의 새 이름이 아니라
    // 다른 수신자 식별자이고, fid 필드는 FID만 받는 반면 token 필드는 전환기 동안 둘 다 받는다. 우리가 저장한
    // 값은 등록 토큰이므로 setFid()로 바꾸면 발송이 거절된다. 서버만 먼저 옮길 수 없고 모바일 클라이언트가
    // 먼저 FID를 올려야 하며, 그 SDK 래퍼도 아직 준비되지 않았다.
    // 전환 조건·순서·미확인 항목은 docs/NOTIFICATIONS.md "FCM 등록 토큰 → FID 전환을 지금 하지 않는 이유" 참고.

    private static final String FCM_MESSAGE_FAILED = "FCM 메시지 발송에 실패했습니다.";
    private static final String FCM_RESPONSE_SIZE_MISMATCH = "FCM 응답 수가 요청 메시지 수와 일치하지 않습니다.";
    // 토큰 자체가 죽은 실패: 저장해 둔 토큰을 지우지 않으면 발송할 때마다 같은 실패가 반복된다
    private static final Set<MessagingErrorCode> INVALID_TOKEN_CODES =
            EnumSet.of(MessagingErrorCode.SENDER_ID_MISMATCH, MessagingErrorCode.UNREGISTERED);
    // 재시도해도 성공할 수 없지만 토큰 탓은 아닌 실패: 요청 자체 결함, APNs 인증 문제 등
    private static final Set<MessagingErrorCode> PERMANENT_FAILURE_CODES =
            EnumSet.of(MessagingErrorCode.INVALID_ARGUMENT, MessagingErrorCode.THIRD_PARTY_AUTH_ERROR);

    private final FirebaseMessaging firebaseMessaging;

    public List<PushSendResult> sendEach(List<Pair<String, PushContent>> tokenToContents) {
        List<Message> messages = tokenToContents.stream()
                .map(pair -> buildMessage(pair.getFirst(), pair.getSecond()))
                .toList();

        BatchResponse batchResponse = call(() -> firebaseMessaging.sendEach(messages));
        return toResults(batchResponse, messages.size());
    }

    public TopicSubscriptionResult subscribeTopic(List<String> tokens, String topic) {
        TopicManagementResponse subscriptionResponse = call(() -> firebaseMessaging.subscribeToTopic(tokens, topic));
        return toResult(subscriptionResponse);
    }

    public TopicSubscriptionResult unsubscribeTopic(List<String> tokens, String topic) {
        TopicManagementResponse subscriptionResponse =
                call(() -> firebaseMessaging.unsubscribeFromTopic(tokens, topic));
        return toResult(subscriptionResponse);
    }

    private List<PushSendResult> toResults(BatchResponse batchResponse, int expectedSize) {
        List<SendResponse> responses = batchResponse.getResponses();
        if (responses.size() != expectedSize) {
            throw new IllegalStateException(FCM_RESPONSE_SIZE_MISMATCH);
        }
        return responses.stream().map(this::toResult).toList();
    }

    private PushSendResult toResult(SendResponse response) {
        if (response.isSuccessful()) {
            return PushSendResult.success(response.getMessageId());
        }

        MessagingErrorCode errorCode = messagingErrorCode(response);
        String codeName = errorCode == null ? null : errorCode.name();
        if (errorCode == null) {
            return PushSendResult.retryableFailure(codeName, errorMessage(response));
        }
        if (INVALID_TOKEN_CODES.contains(errorCode)) {
            return PushSendResult.invalidToken(codeName, errorMessage(response));
        }
        if (PERMANENT_FAILURE_CODES.contains(errorCode)) {
            return PushSendResult.permanentFailure(codeName, errorMessage(response));
        }
        return PushSendResult.retryableFailure(codeName, errorMessage(response));
    }

    private MessagingErrorCode messagingErrorCode(SendResponse response) {
        FirebaseMessagingException exception = response.getException();
        return exception == null ? null : exception.getMessagingErrorCode();
    }

    private String errorMessage(SendResponse response) {
        FirebaseMessagingException exception = response.getException();
        if (exception == null || exception.getMessage() == null) {
            return FCM_MESSAGE_FAILED;
        }
        return exception.getMessage();
    }

    private TopicSubscriptionResult toResult(TopicManagementResponse response) {
        return new TopicSubscriptionResult(response.getFailureCount());
    }

    private Message buildMessage(String token, PushContent content) {
        return Message.builder()
                .setToken(token)
                .setNotification(buildNotification(content))
                .putAllData(content.data())
                .build();
    }

    private Notification buildNotification(PushContent content) {
        return Notification.builder()
                .setTitle(content.title())
                .setBody(content.body())
                .build();
    }

    private <T> T call(FcmCall<T> fcmCall) {
        try {
            return fcmCall.execute();
        } catch (FirebaseMessagingException e) {
            throw BusinessException.of(ErrorCode.FCM_FAILED, e);
        }
    }

    @FunctionalInterface
    private interface FcmCall<T> {

        T execute() throws FirebaseMessagingException;
    }
}

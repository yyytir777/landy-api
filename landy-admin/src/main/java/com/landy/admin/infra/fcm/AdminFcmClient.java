package com.landy.admin.infra.fcm;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidFcmOptions;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.Notification;
import com.google.firebase.messaging.SendResponse;
import com.google.firebase.messaging.TopicManagementResponse;

import com.landy.admin.application.dto.AdminDispatchMessage;
import com.landy.admin.application.dto.AdminFcmTopicError;
import com.landy.admin.application.dto.AdminFcmTopicManagementResponse;
import com.landy.admin.application.dto.AdminPushContent;
import com.landy.admin.application.dto.AdminPushSendResult;
import com.landy.admin.domain.vo.AdminPushMessage;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/**
 * 관리자 FCM 발송과 토픽 구독 관리를 Firebase Admin SDK로 직접 수행한다. 관리자 소유 Firebase 앱({@link AdminFirebaseConfig})을
 * 쓴다.
 *
 * <p>outbox 일괄 발송({@link #sendEach})은 사용자 경로의 발송과 같은 메시지 형태(토큰·제목·본문·data, Android·APNs 설정
 * 없음)로 보내고 같은 규칙으로 결과를 분류한다. 무효 토큰 판정은 토큰 행 삭제로, 오류 코드 이름은 outbox의 {@code last_error_code}
 * 로 이어지므로 분류를 바꾸면 사용자 경로와 함께 바꾼다. Firebase 타입은 이 클래스 안에서 끝나고 밖으로는 결과 타입만 나간다.
 *
 * <p>silent push의 Android 설정(높은 우선순위·collapse key·TTL·분석 라벨)은 batch의 날짜별 silent wakeup
 * 발송({@code SilentWakeupFcmClient})과 같아야 앱이 같은 웨이크업으로 처리한다. 각 모듈의 FCM 클라이언트 테스트가 실제
 * 메시지의 설정 값을 확인하고, 통합 설정 테스트가 공유 설정 값의 일치를 검사한다.
 */
@Component
public class AdminFcmClient {

    // setToken의 deprecation 경고는 사용자 경로의 발송과 같은 이유로 남겨 둔다. 저장한 값은 등록 토큰이라 setFid()로 바꾸면
    // 발송이 거절된다. 전환 조건은 docs/NOTIFICATIONS.md "FCM 등록 토큰 → FID 전환을 지금 하지 않는 이유"를 따른다.

    private static final String FCM_MESSAGE_FAILED = "FCM 메시지 발송에 실패했습니다.";
    private static final String FCM_RESPONSE_SIZE_MISMATCH = "FCM 응답 수가 요청 메시지 수와 일치하지 않습니다.";
    // 토큰 자체가 죽은 실패: 저장해 둔 토큰을 지우지 않으면 발송할 때마다 같은 실패가 반복된다
    private static final Set<MessagingErrorCode> INVALID_TOKEN_CODES =
            EnumSet.of(MessagingErrorCode.SENDER_ID_MISMATCH, MessagingErrorCode.UNREGISTERED);
    // 재시도해도 성공할 수 없지만 토큰 탓은 아닌 실패: 요청 자체 결함, APNs 인증 문제 등
    private static final Set<MessagingErrorCode> PERMANENT_FAILURE_CODES =
            EnumSet.of(MessagingErrorCode.INVALID_ARGUMENT, MessagingErrorCode.THIRD_PARTY_AUTH_ERROR);

    private final ObjectProvider<FirebaseMessaging> firebaseMessaging;
    private final long silentPushTtlMillis;
    private final String silentWakeupAnalyticsLabel;

    public AdminFcmClient(
            @Qualifier(AdminFirebaseConfig.ADMIN_FIREBASE_MESSAGING) ObjectProvider<FirebaseMessaging> firebaseMessaging,
            @Value("${fcm.silent-wakeup.ttl-millis}") long silentPushTtlMillis,
            @Value("${fcm.silent-wakeup.analytics-label}") String silentWakeupAnalyticsLabel) {
        this.firebaseMessaging = firebaseMessaging;
        this.silentPushTtlMillis = silentPushTtlMillis;
        this.silentWakeupAnalyticsLabel = silentWakeupAnalyticsLabel;
    }

    /**
     * 선점한 outbox 메시지를 토큰마다 다른 내용으로 한 번에 보내고 입력 순서에 대응하는 결과를 돌려준다. 응답 수가 요청 수와
     * 다르면 어느 결과가 어느 행인지 알 수 없으므로 묶음 전체를 실패로 던진다.
     */
    public List<AdminPushSendResult> sendEach(List<AdminDispatchMessage> dispatchMessages) {
        List<Message> messages = dispatchMessages.stream()
                .map(message -> buildMessage(message.tokenValue(), message.content()))
                .toList();

        BatchResponse batchResponse = call(() -> firebaseMessaging().sendEach(messages));
        return toResults(batchResponse, messages.size());
    }

    /** 단일 기기에 제목·본문만 있는 표시 알림을 전송하고 외부 서비스의 접수 ID를 반환한다. */
    public String sendToToken(String token, String title, String body) {
        Message message = Message.builder()
                .setToken(token)
                .setNotification(
                        Notification.builder().setTitle(title).setBody(body).build())
                .build();
        return call(() -> firebaseMessaging().send(message));
    }

    /** 개별 기기 토큰을 조회하지 않고 토픽 구독자에게 이미지를 포함할 수 있는 표시 알림을 전송한다. */
    public String sendToTopic(String topic, AdminPushContent content) {
        Message message = Message.builder()
                .setTopic(topic)
                .setNotification(Notification.builder()
                        .setTitle(content.title())
                        .setBody(content.body())
                        .setImage(content.imageUrl())
                        .build())
                .putAllData(content.data())
                .build();
        return call(() -> firebaseMessaging().send(message));
    }

    /** 배너 없이 data-only 메시지로 토픽 구독 기기의 백그라운드 작업을 요청한다. collapse key는 토픽이다. */
    public String sendSilentPushToTopic(String topic, Map<String, String> data) {
        Message message = Message.builder()
                .setTopic(topic)
                .putAllData(data)
                .setAndroidConfig(silentPushAndroidConfig(topic))
                .build();
        return call(() -> firebaseMessaging().send(message));
    }

    /** 지정 기기에만 data-only 메시지를 보내 무음 웨이크업 동작을 점검한다. collapse key는 분석 라벨이다. */
    public String sendSilentPushToToken(String token, Map<String, String> data) {
        Message message = Message.builder()
                .setToken(token)
                .putAllData(data)
                .setAndroidConfig(silentPushAndroidConfig(silentWakeupAnalyticsLabel))
                .build();
        return call(() -> firebaseMessaging().send(message));
    }

    /** 토큰 묶음을 토픽에 구독시키고 공급자의 성공·실패 집계와 토큰별 실패 사유를 반환한다. */
    public AdminFcmTopicManagementResponse subscribe(List<String> tokens, String topic) {
        TopicManagementResponse response = call(() -> firebaseMessaging().subscribeToTopic(tokens, topic));
        return toResponse(response);
    }

    /** 토큰 묶음을 토픽에서 해제하고 공급자의 성공·실패 집계와 토큰별 실패 사유를 반환한다. */
    public AdminFcmTopicManagementResponse unsubscribe(List<String> tokens, String topic) {
        TopicManagementResponse response = call(() -> firebaseMessaging().unsubscribeFromTopic(tokens, topic));
        return toResponse(response);
    }

    /** 관리자 앱은 지연 생성되므로 호출할 때 꺼낸다. 테스트 프로필처럼 앱이 없으면 호출 시점에 실패한다. */
    private FirebaseMessaging firebaseMessaging() {
        return firebaseMessaging.getObject();
    }

    private AdminFcmTopicManagementResponse toResponse(TopicManagementResponse response) {
        List<AdminFcmTopicError> errors = response.getErrors().stream()
                .map(error -> new AdminFcmTopicError(error.getIndex(), error.getReason()))
                .toList();
        return new AdminFcmTopicManagementResponse(response.getSuccessCount(), response.getFailureCount(), errors);
    }

    private List<AdminPushSendResult> toResults(BatchResponse batchResponse, int expectedSize) {
        List<SendResponse> responses = batchResponse.getResponses();
        if (responses.size() != expectedSize) {
            throw new IllegalStateException(FCM_RESPONSE_SIZE_MISMATCH);
        }
        return responses.stream().map(this::toResult).toList();
    }

    private AdminPushSendResult toResult(SendResponse response) {
        if (response.isSuccessful()) {
            return AdminPushSendResult.success(response.getMessageId());
        }

        MessagingErrorCode errorCode = messagingErrorCode(response);
        String codeName = errorCode == null ? null : errorCode.name();
        if (errorCode == null) {
            return AdminPushSendResult.retryableFailure(codeName, errorMessage(response));
        }
        if (INVALID_TOKEN_CODES.contains(errorCode)) {
            return AdminPushSendResult.invalidToken(codeName, errorMessage(response));
        }
        if (PERMANENT_FAILURE_CODES.contains(errorCode)) {
            return AdminPushSendResult.permanentFailure(codeName, errorMessage(response));
        }
        return AdminPushSendResult.retryableFailure(codeName, errorMessage(response));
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

    private Message buildMessage(String token, AdminPushMessage content) {
        return Message.builder()
                .setToken(token)
                .setNotification(Notification.builder()
                        .setTitle(content.title())
                        .setBody(content.body())
                        .build())
                .putAllData(content.data())
                .build();
    }

    private AndroidConfig silentPushAndroidConfig(String collapseKey) {
        return AndroidConfig.builder()
                .setPriority(AndroidConfig.Priority.HIGH)
                .setCollapseKey(collapseKey)
                .setTtl(silentPushTtlMillis)
                .setFcmOptions(AndroidFcmOptions.withAnalyticsLabel(silentWakeupAnalyticsLabel))
                .build();
    }

    /** 공급자 실패를 기존 FCM 오류 계약으로 바꿔 관리자 응답 형식을 유지한다. */
    private <T> T call(FcmCall<T> fcmCall) {
        try {
            return fcmCall.execute();
        } catch (FirebaseMessagingException e) {
            throw AdminException.of(AdminErrorCode.FCM_FAILED, e);
        }
    }

    @FunctionalInterface
    private interface FcmCall<T> {

        T execute() throws FirebaseMessagingException;
    }
}

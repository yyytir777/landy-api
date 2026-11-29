package com.landy.admin.infra.fcm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import com.google.firebase.FirebaseException;
import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidFcmOptions;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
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

@ExtendWith(MockitoExtension.class)
class AdminFcmClientTest {

    @Mock
    private FirebaseMessaging firebaseMessaging;

    @Captor
    private ArgumentCaptor<Message> messageCaptor;

    @Captor
    private ArgumentCaptor<List<Message>> messagesCaptor;

    @Test
    void sendEachSendsTokenMessagesWithTitleBodyAndDataOnlyOnce() throws Exception {
        given(firebaseMessaging.sendEach(any())).willReturn(batchResponse(successResponse(), successResponse()));

        List<AdminPushSendResult> results =
                client().sendEach(List.of(dispatchMessage(1L, "token-1"), dispatchMessage(2L, "token-2")));

        verify(firebaseMessaging).sendEach(messagesCaptor.capture());
        List<Message> messages = messagesCaptor.getValue();
        assertThat(messages).hasSize(2);
        Message first = messages.getFirst();
        assertThat(field(first, "token", String.class)).isEqualTo("token-1");
        assertThat(stringMapField(first, "data")).containsExactlyEntriesOf(Map.of("index", "1"));
        Object notification = field(first, "notification", Object.class);
        assertThat(field(notification, "title", String.class)).isEqualTo("title-1");
        assertThat(field(notification, "body", String.class)).isEqualTo("body-1");
        assertThat(field(notification, "image", String.class)).isNull();
        // 사용자 경로의 outbox 발송과 같이 Android·APNs 설정 없이 보낸다.
        assertThat(field(first, "androidConfig", Object.class)).isNull();
        assertThat(field(first, "apnsConfig", Object.class)).isNull();
        assertThat(results)
                .hasSize(2)
                .allSatisfy(result -> assertThat(result.isSuccess()).isTrue());
    }

    @Test
    void sendEachClassifiesFailuresByRetryabilityAndTokenValidity() throws Exception {
        given(firebaseMessaging.sendEach(any()))
                .willReturn(batchResponse(
                        successResponse(),
                        failedResponse(MessagingErrorCode.INTERNAL, "Internal server error."),
                        failedResponse(MessagingErrorCode.UNREGISTERED, "Requested entity was not found."),
                        failedResponse(MessagingErrorCode.INVALID_ARGUMENT, "Invalid message payload."),
                        failedResponse(MessagingErrorCode.SENDER_ID_MISMATCH, "SenderId mismatch."),
                        failedResponse(MessagingErrorCode.THIRD_PARTY_AUTH_ERROR, "Auth error."),
                        failedResponse(null, "Unknown failure.")));

        List<AdminPushSendResult> results = client().sendEach(List.of(
                dispatchMessage(1L, "token-1"),
                dispatchMessage(2L, "token-2"),
                dispatchMessage(3L, "token-3"),
                dispatchMessage(4L, "token-4"),
                dispatchMessage(5L, "token-5"),
                dispatchMessage(6L, "token-6"),
                dispatchMessage(7L, "token-7")));

        assertThat(results.get(0)).isEqualTo(AdminPushSendResult.success("message-id"));
        assertThat(results.get(1))
                .isEqualTo(AdminPushSendResult.retryableFailure("INTERNAL", "Internal server error."));
        // 토큰 무효도 재시도 불가 실패로 취급하고, 저장한 토큰을 지우는 대상이다.
        assertThat(results.get(2))
                .isEqualTo(AdminPushSendResult.invalidToken("UNREGISTERED", "Requested entity was not found."));
        assertThat(results.get(2).isPermanentFailure()).isTrue();
        // 요청 결함은 재시도 불가지만 토큰 탓이 아니라 정리 대상이 아니다.
        assertThat(results.get(3))
                .isEqualTo(AdminPushSendResult.permanentFailure("INVALID_ARGUMENT", "Invalid message payload."));
        assertThat(results.get(3).isInvalidToken()).isFalse();
        assertThat(results.get(4).isInvalidToken()).isTrue();
        assertThat(results.get(5).status()).isEqualTo(AdminPushSendResult.Status.PERMANENT_FAILURE);
        // 공급자 코드가 없는 실패는 코드 없이 재시도 대상으로 남긴다.
        assertThat(results.get(6)).isEqualTo(AdminPushSendResult.retryableFailure(null, "Unknown failure."));
    }

    @Test
    void sendEachThrowsWhenResponseSizeMismatches() throws Exception {
        given(firebaseMessaging.sendEach(any())).willReturn(batchResponse(successResponse()));

        assertThatThrownBy(() ->
                        client().sendEach(List.of(dispatchMessage(1L, "token-1"), dispatchMessage(2L, "token-2"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("FCM 응답 수가 요청 메시지 수와 일치하지 않습니다.");
    }

    @Test
    void sendEachConvertsWholeBatchFailureToFcmFailedWithDefaultMessage() throws Exception {
        FirebaseMessagingException cause = firebaseMessagingException(MessagingErrorCode.INTERNAL, "fcm failed");
        given(firebaseMessaging.sendEach(any())).willThrow(cause);

        AdminException thrown = catchThrowableOfType(
                AdminException.class, () -> client().sendEach(List.of(dispatchMessage(1L, "token-1"))));

        assertThat(thrown.getErrorCode()).isEqualTo(AdminErrorCode.FCM_FAILED);
        // 묶음 전체 실패의 사유로 outbox에 남는 문구다.
        assertThat(thrown.getMessage()).isEqualTo("FCM 메시지 발송에 실패했습니다.");
        assertThat(thrown.getCause()).isSameAs(cause);
    }

    @Test
    void sendSilentPushToTokenBuildsDataOnlyHighPriorityMessageCollapsedByAnalyticsLabel() throws Exception {
        given(firebaseMessaging.send(any(Message.class))).willReturn("message-id");

        String messageId = client().sendSilentPushToToken("token-1", Map.of("type", "SILENT_WAKEUP"));

        assertThat(messageId).isEqualTo("message-id");
        verify(firebaseMessaging).send(messageCaptor.capture());
        Message message = messageCaptor.getValue();
        assertThat(field(message, "token", String.class)).isEqualTo("token-1");
        assertThat(field(message, "notification", Object.class)).isNull();
        assertThat(stringMapField(message, "data")).containsEntry("type", "SILENT_WAKEUP");

        AndroidConfig androidConfig = field(message, "androidConfig", AndroidConfig.class);
        assertThat(field(androidConfig, "priority", String.class)).isEqualTo("high");
        assertThat(field(androidConfig, "collapseKey", String.class)).isEqualTo("silent_wakeup");
        assertThat(field(androidConfig, "ttl", String.class)).isEqualTo("82800s");
        AndroidFcmOptions fcmOptions = field(androidConfig, "fcmOptions", AndroidFcmOptions.class);
        assertThat(field(fcmOptions, "analyticsLabel", String.class)).isEqualTo("silent_wakeup");
        assertNoAdditionalAndroidOptions(androidConfig);
    }

    @Test
    void sendSilentPushToTopicCollapsesByTopicLikeScheduledWakeup() throws Exception {
        given(firebaseMessaging.send(any(Message.class))).willReturn("message-id");

        client(300_000L, "custom_silent").sendSilentPushToTopic("silent-topic", Map.of("type", "SILENT_WAKEUP"));

        verify(firebaseMessaging).send(messageCaptor.capture());
        Message message = messageCaptor.getValue();
        assertThat(field(message, "topic", String.class)).isEqualTo("silent-topic");
        assertThat(field(message, "notification", Object.class)).isNull();
        assertThat(stringMapField(message, "data")).containsEntry("type", "SILENT_WAKEUP");
        AndroidConfig androidConfig = field(message, "androidConfig", AndroidConfig.class);
        assertThat(field(androidConfig, "priority", String.class)).isEqualTo("high");
        assertThat(field(androidConfig, "collapseKey", String.class)).isEqualTo("silent-topic");
        assertThat(field(androidConfig, "ttl", String.class)).isEqualTo("300s");
        AndroidFcmOptions fcmOptions = field(androidConfig, "fcmOptions", AndroidFcmOptions.class);
        assertThat(field(fcmOptions, "analyticsLabel", String.class)).isEqualTo("custom_silent");
        assertNoAdditionalAndroidOptions(androidConfig);
    }

    @Test
    void sendToTopicKeepsOperatorImageAndData() throws Exception {
        given(firebaseMessaging.send(any(Message.class))).willReturn("message-id");

        client().sendToTopic(
                        "review",
                        new AdminPushContent("제목", "본문", Map.of("screen", "home"), "https://example.com/a.png"));

        verify(firebaseMessaging).send(messageCaptor.capture());
        Message message = messageCaptor.getValue();
        assertThat(field(message, "topic", String.class)).isEqualTo("review");
        assertThat(stringMapField(message, "data")).containsEntry("screen", "home");
        Object notification = field(message, "notification", Object.class);
        assertThat(field(notification, "title", String.class)).isEqualTo("제목");
        assertThat(field(notification, "body", String.class)).isEqualTo("본문");
        assertThat(field(notification, "image", String.class)).isEqualTo("https://example.com/a.png");
    }

    @Test
    void subscribeReportsSuccessFailureAndPerTokenErrors() throws Exception {
        TopicManagementResponse response = mock(TopicManagementResponse.class);
        TopicManagementResponse.Error error = mock(TopicManagementResponse.Error.class);
        given(error.getIndex()).willReturn(1);
        given(error.getReason()).willReturn("invalid-argument");
        given(response.getSuccessCount()).willReturn(1);
        given(response.getFailureCount()).willReturn(1);
        given(response.getErrors()).willReturn(List.of(error));
        given(firebaseMessaging.subscribeToTopic(List.of("token-1", "token-2"), "review"))
                .willReturn(response);

        AdminFcmTopicManagementResponse result = client().subscribe(List.of("token-1", "token-2"), "review");

        assertThat(result)
                .isEqualTo(new AdminFcmTopicManagementResponse(
                        1, 1, List.of(new AdminFcmTopicError(1, "invalid-argument"))));
    }

    @Test
    void unsubscribeConvertsFirebaseMessagingException() throws Exception {
        FirebaseMessagingException cause = firebaseMessagingException(MessagingErrorCode.INTERNAL, "fcm failed");
        given(firebaseMessaging.unsubscribeFromTopic(List.of("token-1"), "silent-topic"))
                .willThrow(cause);

        AdminException thrown = catchThrowableOfType(
                AdminException.class, () -> client().unsubscribe(List.of("token-1"), "silent-topic"));

        assertThat(thrown.getErrorCode()).isEqualTo(AdminErrorCode.FCM_FAILED);
        assertThat(thrown.getCause()).isSameAs(cause);
    }

    @Test
    void sendToTokenConvertsFirebaseMessagingException() throws Exception {
        FirebaseMessagingException cause = firebaseMessagingException(MessagingErrorCode.INTERNAL, "fcm failed");
        given(firebaseMessaging.send(any(Message.class))).willThrow(cause);

        AdminException thrown =
                catchThrowableOfType(AdminException.class, () -> client().sendToToken("token-1", "제목", "본문"));

        assertThat(thrown.getErrorCode()).isEqualTo(AdminErrorCode.FCM_FAILED);
        assertThat(thrown.getCause()).isSameAs(cause);
    }

    private void assertNoAdditionalAndroidOptions(AndroidConfig config) {
        for (String name : List.of(
                "restrictedPackageName",
                "data",
                "notification",
                "directBootOk",
                "bandwidthConstrainedOk",
                "restrictedSatelliteOk")) {
            assertThat(field(config, name, Object.class)).as(name).isNull();
        }
    }

    private AdminFcmClient client() {
        return client(82_800_000L, "silent_wakeup");
    }

    private AdminFcmClient client(long ttlMillis, String analyticsLabel) {
        ObjectProvider<FirebaseMessaging> adminFirebaseMessaging = new ObjectProvider<>() {
            @Override
            public FirebaseMessaging getObject() {
                return firebaseMessaging;
            }
        };
        return new AdminFcmClient(adminFirebaseMessaging, ttlMillis, analyticsLabel);
    }

    private AdminDispatchMessage dispatchMessage(long index, String token) {
        return new AdminDispatchMessage(
                index,
                token,
                new AdminPushMessage("title-" + index, "body-" + index, Map.of("index", Long.toString(index))));
    }

    private BatchResponse batchResponse(SendResponse... responses) {
        List<SendResponse> sendResponses = List.of(responses);
        return new BatchResponse() {
            @Override
            public List<SendResponse> getResponses() {
                return sendResponses;
            }

            @Override
            public int getSuccessCount() {
                return (int) sendResponses.stream()
                        .filter(SendResponse::isSuccessful)
                        .count();
            }

            @Override
            public int getFailureCount() {
                return sendResponses.size() - getSuccessCount();
            }
        };
    }

    private SendResponse successResponse() {
        return invokeSendResponseFactory("fromMessageId", String.class, "message-id");
    }

    private SendResponse failedResponse(MessagingErrorCode errorCode, String message) {
        FirebaseMessagingException exception = firebaseMessagingException(errorCode, message);
        return invokeSendResponseFactory("fromException", FirebaseMessagingException.class, exception);
    }

    private SendResponse invokeSendResponseFactory(String methodName, Class<?> parameterType, Object value) {
        try {
            Method method = SendResponse.class.getDeclaredMethod(methodName, parameterType);
            method.setAccessible(true);
            return (SendResponse) method.invoke(null, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private FirebaseMessagingException firebaseMessagingException(MessagingErrorCode errorCode, String message) {
        try {
            FirebaseException firebaseException =
                    new FirebaseException(com.google.firebase.ErrorCode.INTERNAL, message, null);
            Method method = FirebaseMessagingException.class.getDeclaredMethod(
                    "withMessagingErrorCode", FirebaseException.class, MessagingErrorCode.class);
            method.setAccessible(true);
            return (FirebaseMessagingException) method.invoke(null, firebaseException, errorCode);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T field(Object target, String fieldName, Class<T> type) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            return type.cast(field.get(target));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> stringMapField(Object target, String fieldName) {
        return (Map<String, String>) field(target, fieldName, Map.class);
    }
}

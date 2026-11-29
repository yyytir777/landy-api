package com.landy.core.notification.infra.fcm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.util.Pair;

import com.google.firebase.FirebaseException;
import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.SendResponse;
import com.google.firebase.messaging.TopicManagementResponse;

import com.landy.core.notification.application.dto.PushContent;
import com.landy.core.notification.application.dto.PushSendResult;
import com.landy.core.notification.application.dto.TopicSubscriptionResult;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class FcmSenderTest {

    @Mock
    private FirebaseMessaging firebaseMessaging;

    @Captor
    private ArgumentCaptor<List<Message>> messagesCaptor;

    @Test
    void sendEachClassifiesFailuresByRetryabilityAndTokenValidity() throws Exception {
        given(firebaseMessaging.sendEach(any()))
                .willReturn(batchResponse(
                        successResponse(),
                        failedResponse(MessagingErrorCode.INTERNAL, "Internal server error."),
                        failedResponse(MessagingErrorCode.UNREGISTERED, "Requested entity was not found."),
                        failedResponse(MessagingErrorCode.INVALID_ARGUMENT, "Invalid message payload.")));
        FcmSender fcmSender = fcmSender();

        List<PushSendResult> results = fcmSender.sendEach(List.of(
                Pair.of("token-1", pushMessage(1)),
                Pair.of("token-2", pushMessage(2)),
                Pair.of("token-3", pushMessage(3)),
                Pair.of("token-4", pushMessage(4))));

        verify(firebaseMessaging).sendEach(messagesCaptor.capture());
        assertThat(messagesCaptor.getValue()).hasSize(4);
        assertThat(results).hasSize(4);

        assertThat(results.get(0).status()).isEqualTo(PushSendResult.Status.SUCCESS);
        assertThat(results.get(1).status()).isEqualTo(PushSendResult.Status.RETRYABLE_FAILURE);
        assertThat(results.get(1).errorCode()).isEqualTo("INTERNAL");
        assertThat(results.get(1).errorMessage()).isEqualTo("Internal server error.");
        assertThat(results.get(2).status()).isEqualTo(PushSendResult.Status.INVALID_TOKEN);
        assertThat(results.get(2).errorCode()).isEqualTo("UNREGISTERED");
        assertThat(results.get(2).errorMessage()).isEqualTo("Requested entity was not found.");
        // 토큰 무효도 재시도 불가 실패로 취급해 기존 발송 상태 처리를 유지한다
        assertThat(results.get(2).isPermanentFailure()).isTrue();
        // 요청 결함은 재시도 불가지만 토큰 탓이 아니라 정리 대상이 아니다
        assertThat(results.get(3).status()).isEqualTo(PushSendResult.Status.PERMANENT_FAILURE);
        assertThat(results.get(3).isInvalidToken()).isFalse();
    }

    @Test
    void sendEachTreatsSenderIdMismatchAsInvalidToken() throws Exception {
        given(firebaseMessaging.sendEach(any()))
                .willReturn(batchResponse(failedResponse(MessagingErrorCode.SENDER_ID_MISMATCH, "SenderId mismatch.")));
        FcmSender fcmSender = fcmSender();

        List<PushSendResult> results = fcmSender.sendEach(List.of(Pair.of("token-1", pushMessage(1))));

        assertThat(results.get(0).isInvalidToken()).isTrue();
    }

    @Test
    void sendEachThrowsWhenResponseSizeMismatches() throws Exception {
        given(firebaseMessaging.sendEach(any())).willReturn(batchResponse(successResponse()));
        FcmSender fcmSender = fcmSender();

        assertThatThrownBy(() -> fcmSender.sendEach(
                        List.of(Pair.of("token-1", pushMessage(1)), Pair.of("token-2", pushMessage(2)))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void topicSubscriptionReportsFailureCountForSilentWakeupManager() throws Exception {
        TopicManagementResponse response = topicManagementResponse(1);
        given(firebaseMessaging.subscribeToTopic(List.of("token-1", "token-2"), "silent-topic"))
                .willReturn(response);

        TopicSubscriptionResult result = fcmSender().subscribeTopic(List.of("token-1", "token-2"), "silent-topic");

        assertThat(result.failureCount()).isEqualTo(1);
        assertThat(result.hasFailure()).isTrue();
    }

    @Test
    void topicUnsubscriptionConvertsFirebaseMessagingException() throws Exception {
        FirebaseMessagingException cause = firebaseMessagingException(MessagingErrorCode.INTERNAL, "fcm failed");
        given(firebaseMessaging.unsubscribeFromTopic(List.of("token-1"), "silent-topic"))
                .willThrow(cause);

        BusinessException thrown = catchThrowableOfType(
                BusinessException.class, () -> fcmSender().unsubscribeTopic(List.of("token-1"), "silent-topic"));

        assertThat(thrown.getErrorCode()).isEqualTo(ErrorCode.FCM_FAILED);
        assertThat(thrown.getCause()).isSameAs(cause);
    }

    private PushContent pushMessage(int index) {
        return PushContent.builder()
                .title("title-" + index)
                .body("body-" + index)
                .data(Map.of("index", Integer.toString(index)))
                .build();
    }

    private FcmSender fcmSender() {
        return new FcmSender(firebaseMessaging);
    }

    /** SDK의 응답 생성자는 공개되지 않아 실패 건수만 고정한 응답을 만든다. */
    private TopicManagementResponse topicManagementResponse(int failureCount) {
        TopicManagementResponse response = mock(TopicManagementResponse.class);
        given(response.getFailureCount()).willReturn(failureCount);
        return response;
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
}

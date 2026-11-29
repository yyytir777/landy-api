package com.landy.batch.notification.infra.batch.fcm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.google.firebase.FirebaseException;
import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.AndroidFcmOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class SilentWakeupFcmClientTest {

    @Mock
    private FirebaseMessaging firebaseMessaging;

    @Captor
    private ArgumentCaptor<Message> messageCaptor;

    @Test
    void sendSilentPushToTopicBuildsDataOnlyHighPriorityMessage() throws Exception {
        given(firebaseMessaging.send(any(Message.class))).willReturn("message-id");
        SilentWakeupFcmClient client = new SilentWakeupFcmClient(firebaseMessaging, 300_000L, "custom_silent");

        String messageId = client.sendSilentPushToTopic("silent-topic", Map.of("type", "SILENT_WAKEUP"));

        assertThat(messageId).isEqualTo("message-id");
        verify(firebaseMessaging).send(messageCaptor.capture());
        Message message = messageCaptor.getValue();
        assertThat(field(message, "topic", String.class)).isEqualTo("silent-topic");
        assertThat(field(message, "notification", Object.class)).isNull();
        assertThat(stringMapField(message, "data")).containsEntry("type", "SILENT_WAKEUP");

        AndroidConfig androidConfig = field(message, "androidConfig", AndroidConfig.class);
        assertThat(field(androidConfig, "priority", String.class)).isEqualTo("high");
        assertThat(field(androidConfig, "collapseKey", String.class)).isEqualTo("silent-topic");
        assertThat(field(androidConfig, "ttl", String.class)).isEqualTo("300s");
        assertThat(field(androidConfig, "restrictedPackageName", Object.class)).isNull();
        assertThat(field(androidConfig, "data", Object.class)).isNull();
        assertThat(field(androidConfig, "notification", Object.class)).isNull();
        assertThat(field(androidConfig, "directBootOk", Object.class)).isNull();
        assertThat(field(androidConfig, "bandwidthConstrainedOk", Object.class)).isNull();
        assertThat(field(androidConfig, "restrictedSatelliteOk", Object.class)).isNull();

        AndroidFcmOptions fcmOptions = field(androidConfig, "fcmOptions", AndroidFcmOptions.class);
        assertThat(field(fcmOptions, "analyticsLabel", String.class)).isEqualTo("custom_silent");
    }

    @Test
    void sendSilentPushToTopicConvertsFirebaseMessagingException() throws Exception {
        FirebaseMessagingException cause = firebaseMessagingException(MessagingErrorCode.INTERNAL, "fcm failed");
        given(firebaseMessaging.send(any(Message.class))).willThrow(cause);
        SilentWakeupFcmClient client = new SilentWakeupFcmClient(firebaseMessaging, 82_800_000L, "silent_wakeup");

        BusinessException thrown = catchThrowableOfType(
                BusinessException.class,
                () -> client.sendSilentPushToTopic("silent-topic", Map.of("type", "SILENT_WAKEUP")));

        assertThat(thrown.getErrorCode()).isEqualTo(ErrorCode.FCM_FAILED);
        assertThat(thrown.getCause()).isSameAs(cause);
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

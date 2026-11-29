package com.landy.core.notification.application.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.notification.application.dto.TopicSubscriptionResult;
import com.landy.core.notification.implementation.device.SilentWakeupSubscriptionManager;
import com.landy.core.notification.infra.fcm.FcmSender;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class SilentWakeupServiceTest {

    private static final String TOPIC = "silent-topic";
    private static final String TOKEN = "token-1";

    @Mock
    private FcmSender fcmSender;

    private SilentWakeupService service;

    @BeforeEach
    void setUp() {
        service = new SilentWakeupService(new SilentWakeupSubscriptionManager(fcmSender, TOPIC));
    }

    @ParameterizedTest
    @EnumSource(Operation.class)
    void returnsTrueWhenTopicOperationSucceeds(Operation operation) {
        given(operation.topicCall.apply(fcmSender)).willReturn(successResult());

        assertThat(operation.serviceCall.test(service)).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Operation.class)
    void returnsFalseWhenTopicOperationHasFailure(Operation operation) {
        given(operation.topicCall.apply(fcmSender)).willReturn(failureResult());

        assertThat(operation.serviceCall.test(service)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(Operation.class)
    void returnsFalseWhenFcmFails(Operation operation) {
        given(operation.topicCall.apply(fcmSender)).willThrow(BusinessException.of(ErrorCode.FCM_FAILED));

        assertThat(operation.serviceCall.test(service)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(Operation.class)
    void propagatesNonFcmBusinessException(Operation operation) {
        given(operation.topicCall.apply(fcmSender)).willThrow(BusinessException.of(ErrorCode.INVALID_REQUEST));

        assertThatThrownBy(() -> operation.serviceCall.test(service))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    private TopicSubscriptionResult successResult() {
        return new TopicSubscriptionResult(0);
    }

    private TopicSubscriptionResult failureResult() {
        return new TopicSubscriptionResult(1);
    }

    /** 구독과 해제는 같은 실패 처리 규칙을 따르므로 FCM 호출과 서비스 호출만 바꿔 검증한다. */
    enum Operation {
        SUBSCRIBE(sender -> sender.subscribeTopic(List.of(TOKEN), TOPIC), service -> service.subscribe(TOKEN)),
        UNSUBSCRIBE(sender -> sender.unsubscribeTopic(List.of(TOKEN), TOPIC), service -> service.unsubscribe(TOKEN));

        private final Function<FcmSender, TopicSubscriptionResult> topicCall;
        private final Predicate<SilentWakeupService> serviceCall;

        Operation(Function<FcmSender, TopicSubscriptionResult> topicCall, Predicate<SilentWakeupService> serviceCall) {
            this.topicCall = topicCall;
            this.serviceCall = serviceCall;
        }
    }
}

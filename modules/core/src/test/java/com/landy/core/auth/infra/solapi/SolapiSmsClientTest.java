package com.landy.core.auth.infra.solapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.solapi.sdk.message.exception.SolapiMessageNotReceivedException;
import com.solapi.sdk.message.model.Message;
import com.solapi.sdk.message.service.DefaultMessageService;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class SolapiSmsClientTest {

    @Mock
    private DefaultMessageService messageService;

    private SolapiSmsClient smsClient;

    @BeforeEach
    void setUp() {
        smsClient = new SolapiSmsClient(messageService, "010-0000-0000");
    }

    @Test
    @DisplayName("SDK Message를 만들어 Solapi로 보낸다")
    void sendVerificationCode_sendsMessage() throws Exception {
        smsClient.sendVerificationCode("010-1234-5678", "123456");

        ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
        verify(messageService).send(captor.capture());
        Message message = captor.getValue();
        assertThat(message.getFrom()).isEqualTo("01000000000");
        assertThat(message.getTo()).isEqualTo("01012345678");
        assertThat(message.getText()).isEqualTo("[Landy] 인증번호는 123456입니다.");
    }

    @Test
    @DisplayName("Solapi 수신 실패 예외는 SMS_SEND_FAILED로 변환한다")
    void sendVerificationCode_notReceived_throwsSmsSendFailed() throws Exception {
        doThrow(new SolapiMessageNotReceivedException("not received"))
                .when(messageService)
                .send(any(Message.class));

        assertSmsSendFailed();
    }

    private void assertSmsSendFailed() {
        assertThatThrownBy(() -> smsClient.sendVerificationCode("010-1234-5678", "123456"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.SMS_SEND_FAILED);
    }
}

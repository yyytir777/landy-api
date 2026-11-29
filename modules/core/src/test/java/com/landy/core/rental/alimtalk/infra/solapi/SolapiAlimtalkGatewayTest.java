package com.landy.core.rental.alimtalk.infra.solapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.solapi.sdk.message.dto.request.SendRequestConfig;
import com.solapi.sdk.message.dto.response.MultipleDetailMessageSentResponse;
import com.solapi.sdk.message.exception.SolapiApiKeyException;
import com.solapi.sdk.message.exception.SolapiMessageNotReceivedException;
import com.solapi.sdk.message.exception.SolapiUnknownException;
import com.solapi.sdk.message.model.FailedMessage;
import com.solapi.sdk.message.model.Message;
import com.solapi.sdk.message.model.MessageType;

import com.landy.core.rental.alimtalk.application.send.AlimtalkDispatch;
import com.landy.core.rental.alimtalk.application.send.AlimtalkSubmission;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;

/**
 * 공급자에게 실제로 무엇을 보내는지와 응답 3분류를 고정한다.
 *
 * <p>접수 여부가 불명확한 경우 재시도하지 않는 것이 핵심이다. 여기서 한 번 더 보내면 세입자가 같은 알림톡을 두 번 받고
 * 과금도 두 번 된다.
 */
@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class SolapiAlimtalkGatewayTest {

    private static final String CORRELATION_ID = "42";

    @Mock
    private SolapiAlimtalkClient messageService;

    @Captor
    private ArgumentCaptor<Message> messageCaptor;

    @Captor
    private ArgumentCaptor<SendRequestConfig> configCaptor;

    private SolapiAlimtalkGateway gateway;

    @BeforeEach
    void setUp() {
        gateway = new SolapiAlimtalkGateway(messageService, "test-key", "test-secret");
    }

    @Test
    @DisplayName("설정된 채널·템플릿과 #{...} 변수 키 그대로 보내고 SMS 대체발송과 중복 접수를 끈다")
    void sendsConfiguredChannelAndTemplate() throws Exception {
        given(messageService.send(any(Message.class), any(SendRequestConfig.class), nullable(String.class), anyMap()))
                .willReturn(accepted("m1", "2000", CORRELATION_ID));

        var result = gateway.submit(dispatch(), CORRELATION_ID);

        assertThat(result.status()).isEqualTo(AlimtalkStatus.SENT);
        assertThat(result.messageId()).isEqualTo("m1");
        assertThat(result.providerCode()).isEqualTo("2000");

        verify(messageService).send(messageCaptor.capture(), configCaptor.capture(), isNull(), eq(Map.of()));
        Message sent = messageCaptor.getValue();
        assertThat(sent.getType()).isEqualTo(MessageType.ATA);
        assertThat(sent.getTo()).isEqualTo("01012345678");
        assertThat(sent.getCountry()).isEqualTo("82");
        assertThat(sent.getCustomFields()).containsEntry("alimtalkId", "42");
        assertThat(sent.getKakaoOptions().getPfId()).isEqualTo("pf-test");
        assertThat(sent.getKakaoOptions().getTemplateId()).isEqualTo("overdue-template");
        assertThat(sent.getKakaoOptions().getDisableSms()).isTrue();
        // SDK formatVariables가 이미 #{...} 형태인 키를 다시 감싸거나 누락하지 않아야 미리보기와 실제 발송이 같다.
        assertThat(sent.getKakaoOptions().variables)
                .containsOnlyKeys("#{세대정보}", "#{청구항목}", "#{납부액}", "#{경과일}")
                .containsEntry("#{납부액}", "350,000");
        assertThat(configCaptor.getValue().getAllowDuplicates()).isFalse();
        assertThat(configCaptor.getValue().getShowMessageList()).isTrue();
    }

    @Test
    @DisplayName("승인 제목과 렌더링한 액션은 변수 맵과 분리하여 같은 요청의 transport로 넘긴다")
    void forwardsApprovedTitleAndActions() throws Exception {
        Map<String, Object> options = Map.of(
                "buttons",
                List.of(Map.of("buttonType", "WL", "buttonName", "납부 확인", "linkMo", "https://example.com/42")));
        given(messageService.send(any(Message.class), any(SendRequestConfig.class), eq("임대료 미납 안내"), eq(options)))
                .willReturn(accepted("m1", "2000", CORRELATION_ID));
        AlimtalkDispatch dispatch = new AlimtalkDispatch(
                "01012345678", "pf-test", "overdue-template", Map.of("#{납부액}", "350,000"), "임대료 미납 안내", options);

        assertThat(gateway.submit(dispatch, CORRELATION_ID).status()).isEqualTo(AlimtalkStatus.SENT);
        verify(messageService).send(messageCaptor.capture(), configCaptor.capture(), eq("임대료 미납 안내"), eq(options));
        assertThat(messageCaptor.getValue().getKakaoOptions().variables).containsOnlyKeys("#{납부액}");
    }

    @Test
    @DisplayName("공급자 예외는 접수 불명으로 남기고 다시 보내지 않으며, 수신 번호와 본문을 운영 로그로 보내지 않는다")
    void providerExceptionIsUnknownNotRetriedAndNotLogged(CapturedOutput output) throws Exception {
        willThrow(new SolapiUnknownException("to=01012345678, text=private-rent-message"))
                .given(messageService)
                .send(any(Message.class), any(SendRequestConfig.class), nullable(String.class), anyMap());

        assertThat(gateway.submit(dispatch(), CORRELATION_ID).status()).isEqualTo(AlimtalkStatus.UNKNOWN);
        verify(messageService).send(any(Message.class), any(SendRequestConfig.class), nullable(String.class), anyMap());

        assertThat(output)
                .contains("correlationId=42", "exceptionType=SolapiUnknownException")
                .doesNotContain("01012345678", "private-rent-message");
    }

    @Test
    @DisplayName("전 건 거절 예외는 접수 불명이 아니라 확실한 미발송으로 기록한다")
    void allRejectedExceptionIsKnownFailure() throws Exception {
        // SDK는 그룹의 전 건이 거절되면 응답을 돌려주지 않고 이 예외에 거절 목록을 실어 던진다.
        // 1건만 보내는 이 경로에서 등록 거절은 이 모양으로 온다. 운영자가 확실한 미발송과 불명을 구분해야 한다.
        willAnswer(invocation -> {
                    throw rejection(failed("01012345678", "ATA", "3059"));
                })
                .given(messageService)
                .send(any(Message.class), any(SendRequestConfig.class), nullable(String.class), anyMap());

        AlimtalkSubmission submission = gateway.submit(dispatch(), CORRELATION_ID);

        assertThat(submission.status()).isEqualTo(AlimtalkStatus.FAILED);
        assertThat(submission.providerCode()).isEqualTo("3059");
    }

    @Test
    @DisplayName("우리가 보낸 수신번호가 아닌 거절은 미발송으로 단정하지 않는다")
    void rejectionForAnotherRecipientIsUnknown() throws Exception {
        willAnswer(invocation -> {
                    throw rejection(failed("01099998888", "ATA", "3059"));
                })
                .given(messageService)
                .send(any(Message.class), any(SendRequestConfig.class), nullable(String.class), anyMap());

        assertThat(gateway.submit(dispatch(), CORRELATION_ID).status()).isEqualTo(AlimtalkStatus.UNKNOWN);
    }

    @Test
    @DisplayName("접수와 거절이 섞인 응답은 미발송으로 접지 않는다")
    void partiallyAcceptedResponseIsNotFailure() throws Exception {
        // 일부라도 나간 응답을 확실한 미발송으로 읽으면 운영자가 실제 접수 사실을 놓친다.
        given(messageService.send(any(Message.class), any(SendRequestConfig.class), nullable(String.class), anyMap()))
                .willReturn(new MultipleDetailMessageSentResponse(
                        List.of(failed("01012345678", "ATA", "3059")),
                        null,
                        accepted("m1", "2000", CORRELATION_ID).getMessageList()));

        assertThat(gateway.submit(dispatch(), CORRELATION_ID).status()).isEqualTo(AlimtalkStatus.UNKNOWN);
    }

    @Test
    @DisplayName("접수도 거절도 없는 응답은 접수 불명이다")
    void emptyResponseIsUnknown() throws Exception {
        given(messageService.send(any(Message.class), any(SendRequestConfig.class), nullable(String.class), anyMap()))
                .willReturn(new MultipleDetailMessageSentResponse(List.of(), null, List.of()));

        assertThat(gateway.submit(dispatch(), CORRELATION_ID).status()).isEqualTo(AlimtalkStatus.UNKNOWN);
    }

    @Test
    @DisplayName("다른 요청의 접수 결과를 우리 발송의 성공으로 읽지 않는다")
    void mismatchedCorrelationIsUnknown() throws Exception {
        given(messageService.send(any(Message.class), any(SendRequestConfig.class), nullable(String.class), anyMap()))
                .willReturn(accepted("m1", "2000", "99"));

        assertThat(gateway.submit(dispatch(), CORRELATION_ID).status()).isEqualTo(AlimtalkStatus.UNKNOWN);
    }

    @Test
    @DisplayName("시그니처에 선언되지 않은 checked 예외가 나와도 접수 불명으로 막는다")
    void undeclaredCheckedExceptionIsContained() throws Exception {
        willAnswer(invocation -> {
                    throw new SolapiApiKeyException("invalid api key");
                })
                .given(messageService)
                .send(any(Message.class), any(SendRequestConfig.class), nullable(String.class), anyMap());

        assertThat(gateway.submit(dispatch(), CORRELATION_ID).status()).isEqualTo(AlimtalkStatus.UNKNOWN);
    }

    @Test
    @DisplayName("자격 증명이 비었거나 미설정 기본값이면 설정되지 않은 것으로 본다")
    void treatsPlaceholderCredentialsAsUnconfigured() {
        assertThat(new SolapiAlimtalkGateway(messageService, "", "secret").isConfigured())
                .isFalse();
        assertThat(new SolapiAlimtalkGateway(messageService, "-", "-").isConfigured())
                .isFalse();
        assertThat(new SolapiAlimtalkGateway(messageService, "key", "secret").isConfigured())
                .isTrue();
    }

    private MultipleDetailMessageSentResponse accepted(String messageId, String statusCode, String alimtalkId) {
        MultipleDetailMessageSentResponse.MessageList accepted = new MultipleDetailMessageSentResponse.MessageList(
                messageId, statusCode, Map.of("alimtalkId", alimtalkId), null);
        return new MultipleDetailMessageSentResponse(List.of(), null, List.of(accepted));
    }

    private FailedMessage failed(String to, String type, String statusCode) {
        FailedMessage failed = new FailedMessage();
        failed.setTo(to);
        failed.setType(type);
        failed.setStatusCode(statusCode);
        return failed;
    }

    private SolapiMessageNotReceivedException rejection(FailedMessage... failedMessages) {
        SolapiMessageNotReceivedException exception = new SolapiMessageNotReceivedException("메시지 발송 접수에 실패했습니다.");
        exception.setFailedMessageList(List.of(failedMessages));
        return exception;
    }

    private AlimtalkDispatch dispatch() {
        return new AlimtalkDispatch(
                "01012345678",
                "pf-test",
                "overdue-template",
                Map.of("#{세대정보}", "101호 홍길동님", "#{청구항목}", "임대료", "#{납부액}", "350,000", "#{경과일}", "3"));
    }
}

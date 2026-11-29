package com.landy.admin.infra.solapi;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.solapi.sdk.message.dto.request.SendRequestConfig;
import com.solapi.sdk.message.dto.response.MultipleDetailMessageSentResponse;
import com.solapi.sdk.message.exception.SolapiMessageNotReceivedException;
import com.solapi.sdk.message.model.FailedMessage;
import com.solapi.sdk.message.model.Message;
import com.solapi.sdk.message.model.MessageType;
import com.solapi.sdk.message.model.kakao.KakaoOption;

import lombok.extern.slf4j.Slf4j;

import com.landy.admin.application.dto.AdminAlimtalkDispatch;
import com.landy.admin.application.dto.AdminAlimtalkSubmission;
import com.landy.admin.domain.type.AdminAlimtalkStatus;

/**
 * 관리자 테스트 알림톡을 Solapi로 제출하고 응답을 해석한다. 실제로 과금되는 발송이다.
 *
 * <p>요청 형태(ATA, 국가 코드, 상관 식별자, SMS 대체발송 끔, 중복 접수 금지)와 응답 3분류는 사용자 경로의 알림톡 제출과 같다.
 * 개별 등록 거절만 확실한 미발송({@code FAILED})으로 인정한다. 예외·응답 불일치는 전부 {@code UNKNOWN}이며 여기서 재시도하지
 * 않는다. 유료 메시지에서 "모르겠으니 한 번 더"는 이중 발송이자 이중 과금이다. HTTP 재제출은 {@link AdminSolapiAlimtalkClient}가
 * 차단한다.
 *
 * <p>SDK의 예외는 전부 checked인데 Kotlin이라 선언 없이 던진다. {@code RuntimeException}만 잡으면 자격증명 오류 같은 흔한
 * 실패가 그대로 새어 나가므로 {@code Exception}을 잡는다. 수신 번호와 본문은 운영 로그로 보내지 않는다.
 */
@Slf4j
@Component
public class AdminSolapiAlimtalkSender {

    private static final String COUNTRY_KOREA = "82";
    private static final String CORRELATION_FIELD = "alimtalkId";
    /** 공통 landy-runtime.yml의 기본값이 빈 문자열이 아니라 리터럴 "-"라 미설정 판정에 함께 넣는다. */
    private static final String UNSET_PLACEHOLDER = "-";

    private final AdminSolapiAlimtalkClient adminSolapiAlimtalkClient;
    private final String apiKey;
    private final String apiSecret;

    public AdminSolapiAlimtalkSender(
            AdminSolapiAlimtalkClient adminSolapiAlimtalkClient,
            @Value("${solapi.api-key:}") String apiKey,
            @Value("${solapi.api-secret:}") String apiSecret) {
        this.adminSolapiAlimtalkClient = adminSolapiAlimtalkClient;
        this.apiKey = apiKey;
        this.apiSecret = apiSecret;
    }

    /** 자격 증명이 설정돼 있는지다. 미설정이면 테스트 발송 API가 503으로 거절한다. */
    public boolean isConfigured() {
        return hasValue(apiKey) && hasValue(apiSecret);
    }

    /**
     * 한 번만 제출한다. {@code correlationId}는 공급자 응답이 우리 요청의 것인지 대조하는 데만 쓴다. 다른 요청의 접수 결과를
     * 우리 발송의 성공으로 읽으면 실제로 나가지 않은 건이 성공으로 남는다.
     */
    public AdminAlimtalkSubmission submit(AdminAlimtalkDispatch dispatch, String correlationId) {
        try {
            MultipleDetailMessageSentResponse response = adminSolapiAlimtalkClient.send(
                    toSolapiMessage(dispatch, correlationId),
                    sendConfig(),
                    dispatch.title(),
                    dispatch.templateOptions());
            return classify(dispatch, correlationId, response);
        } catch (SolapiMessageNotReceivedException rejection) {
            // 전 건 거절은 응답이 아니라 이 예외로 온다. 확실한 미발송이므로 UNKNOWN이 아니라 FAILED다.
            log.warn(
                    "알림톡 등록 거절: correlationId={}, exceptionType={}",
                    correlationId,
                    rejection.getClass().getSimpleName());
            return classifyRejection(dispatch, correlationId, rejection.getFailedMessageList());
        } catch (Exception exception) {
            // 접수 여부를 모르는 상태다. 여기서 다시 보내면 이중 발송이 되므로 UNKNOWN으로 남기고 끝낸다.
            log.warn(
                    "알림톡 접수 결과 불명: correlationId={}, exceptionType={}",
                    correlationId,
                    exception.getClass().getSimpleName());
            return AdminAlimtalkSubmission.unknown();
        }
    }

    private Message toSolapiMessage(AdminAlimtalkDispatch dispatch, String correlationId) {
        KakaoOption kakaoOption = new KakaoOption();
        kakaoOption.setPfId(dispatch.pfId());
        kakaoOption.setTemplateId(dispatch.templateId());
        // 키가 이미 #{...} 형태면 SDK가 그대로 둔다. 미리보기와 같은 맵이어야 실제 발송이 갈라지지 않는다.
        kakaoOption.setVariables(new HashMap<>(dispatch.variables()));
        kakaoOption.setDisableSms(true);

        Message solapiMessage = new Message();
        solapiMessage.setType(MessageType.ATA);
        solapiMessage.setTo(dispatch.phone());
        solapiMessage.setCountry(COUNTRY_KOREA);
        solapiMessage.setCustomFields(Map.of(CORRELATION_FIELD, correlationId));
        solapiMessage.setKakaoOptions(kakaoOption);
        return solapiMessage;
    }

    private SendRequestConfig sendConfig() {
        SendRequestConfig config = new SendRequestConfig(null, false, true, null);
        config.setAllowDuplicates(false);
        config.setShowMessageList(true);
        return config;
    }

    /**
     * 접수 1건·거절 0건이고 상관 식별자가 우리 요청과 같을 때만 접수로 인정한다. 다른 요청의 결과를 우리 발송의 성공으로 읽으면
     * 실제로는 나가지 않은 건이 SENT로 남는다.
     */
    private AdminAlimtalkSubmission classify(
            AdminAlimtalkDispatch dispatch, String correlationId, MultipleDetailMessageSentResponse response) {
        List<MultipleDetailMessageSentResponse.MessageList> accepted =
                response.getMessageList() == null ? List.of() : response.getMessageList();
        List<FailedMessage> rejected =
                response.getFailedMessageList() == null ? List.of() : response.getFailedMessageList();

        if (accepted.size() == 1 && rejected.isEmpty()) {
            MultipleDetailMessageSentResponse.MessageList value = accepted.getFirst();
            String messageId = safeId(value.getMessageId());
            if (messageId != null && isSameRequest(value.getCustomFields(), correlationId)) {
                return new AdminAlimtalkSubmission(AdminAlimtalkStatus.SENT, messageId, code(value.getStatusCode()));
            }
        }
        // 접수가 한 건이라도 있으면 거절로 읽지 않는다. 일부라도 나간 응답을 미발송으로 단정하면
        // 운영자가 실제 접수 사실을 놓치므로 접수 불명으로 남긴다.
        if (accepted.isEmpty()) {
            AdminAlimtalkSubmission rejection = classifyRejection(dispatch, correlationId, rejected);
            if (rejection.status() == AdminAlimtalkStatus.FAILED) {
                return rejection;
            }
        }
        log.warn(
                "알림톡 접수 응답을 해석할 수 없습니다: correlationId={}, accepted={}, rejected={}",
                correlationId,
                accepted.size(),
                rejected.size());
        return AdminAlimtalkSubmission.unknown();
    }

    /**
     * 거절 목록이 우리가 보낸 그 1건을 가리킬 때만 {@code FAILED}로 인정한다. 정상 응답 경로와 예외 경로가 같은 규칙을 써야
     * 남의 요청 결과나 해석 못 한 응답이 "확실히 안 나갔다"로 보고되지 않는다.
     */
    private AdminAlimtalkSubmission classifyRejection(
            AdminAlimtalkDispatch dispatch, String correlationId, List<FailedMessage> rejected) {
        if (rejected != null && rejected.size() == 1) {
            FailedMessage value = rejected.getFirst();
            if (dispatch.phone().equals(value.getTo()) && MessageType.ATA.name().equals(value.getType())) {
                return new AdminAlimtalkSubmission(
                        AdminAlimtalkStatus.FAILED, safeId(value.getMessageId()), code(value.getStatusCode()));
            }
        }
        log.warn(
                "알림톡 거절 응답을 해석할 수 없습니다: correlationId={}, rejected={}",
                correlationId,
                rejected == null ? 0 : rejected.size());
        return AdminAlimtalkSubmission.unknown();
    }

    private static boolean isSameRequest(Map<String, String> customFields, String correlationId) {
        return customFields != null && correlationId.equals(customFields.get(CORRELATION_FIELD));
    }

    private static boolean hasValue(String value) {
        return value != null && !value.isBlank() && !UNSET_PLACEHOLDER.equals(value);
    }

    private static String safeId(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{1,100}") ? value : null;
    }

    private static String code(String value) {
        return value != null && value.matches("[0-9]{4}") ? value : null;
    }
}

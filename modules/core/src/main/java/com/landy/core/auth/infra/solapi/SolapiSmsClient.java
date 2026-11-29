package com.landy.core.auth.infra.solapi;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.solapi.sdk.message.exception.SolapiEmptyResponseException;
import com.solapi.sdk.message.exception.SolapiMessageNotReceivedException;
import com.solapi.sdk.message.exception.SolapiUnknownException;
import com.solapi.sdk.message.model.Message;
import com.solapi.sdk.message.service.DefaultMessageService;

import lombok.extern.slf4j.Slf4j;

import com.landy.core.auth.implementation.VerificationSmsGateway;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@Slf4j
@Component
public class SolapiSmsClient implements VerificationSmsGateway {

    private static final String VERIFICATION_TEXT = "[Landy] 인증번호는 %s입니다.";

    private final DefaultMessageService messageService;
    private final String sender;

    public SolapiSmsClient(
            final DefaultMessageService messageService, @Value("${solapi.sender:}") final String sender) {
        this.messageService = messageService;
        this.sender = sender;
    }

    public void sendVerificationCode(String phone, String code) {
        try {
            Message verificationMessage = message(phone, code);
            messageService.send(verificationMessage);
        } catch (SolapiMessageNotReceivedException | SolapiEmptyResponseException | SolapiUnknownException e) {
            log.warn("Solapi SMS 발송 실패: message={}", e.getMessage());
            throw BusinessException.of(ErrorCode.SMS_SEND_FAILED);
        }
    }

    private Message message(String phone, String code) {
        Message message = new Message();
        String senderPhone = normalizePhone(sender);
        message.setFrom(senderPhone);
        String recipientPhone = normalizePhone(phone);
        message.setTo(recipientPhone);
        String verificationText = VERIFICATION_TEXT.formatted(code);
        message.setText(verificationText);
        return message;
    }

    private String normalizePhone(String phone) {
        // 010-1234-1234 형태의 휴대폰 번호를 API 요구사항에 따라 01012341234 형태로 변경
        return phone.replace("-", "");
    }
}

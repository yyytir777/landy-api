package com.landy.core.sms.implementation;

import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.sms.domain.entity.SmsTemplate;
import com.landy.core.sms.infra.persistence.SmsTemplateRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 템플릿 조회의 soft delete와 소유권 조건을 한곳에 둔다. */
@Component
@RequiredArgsConstructor
public class SmsTemplateReader {

    private final SmsTemplateRepository smsTemplateRepository;

    /**
     * 사용자 목록에 노출할 활성 템플릿을 조회한다.
     */
    public List<SmsTemplate> findActive(Long userId) {
        return smsTemplateRepository.findAllActiveByUserId(userId);
    }

    /**
     * 수정·삭제 전에 템플릿 존재와 소유권을 확인해 다른 사용자의 내용 변경을 막는다.
     */
    public SmsTemplate getAccessibleTemplate(Long userId, Long smsTemplateId) {
        SmsTemplate template = smsTemplateRepository
                .findBySmsTemplateIdAndDeletedAtIsNull(smsTemplateId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.SMS_TEMPLATE_NOT_FOUND));
        if (!Objects.equals(template.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.SMS_TEMPLATE_FORBIDDEN);
        }

        return template;
    }
}

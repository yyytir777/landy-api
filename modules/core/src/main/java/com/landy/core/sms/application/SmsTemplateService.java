package com.landy.core.sms.application;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.sms.domain.entity.SmsTemplate;
import com.landy.core.sms.implementation.SmsResponseMapper;
import com.landy.core.sms.implementation.SmsTemplateReader;
import com.landy.core.sms.implementation.SmsTemplateWriter;
import com.landy.usecases.sms.application.SmsTemplateUseCase;
import com.landy.usecases.sms.application.dto.CreateSmsTemplateCommand;
import com.landy.usecases.sms.application.dto.SmsTemplateListResponse;
import com.landy.usecases.sms.application.dto.SmsTemplateResponse;
import com.landy.usecases.sms.application.dto.UpdateSmsTemplateCommand;

/** 템플릿 시드·조회와 사용자 편집을 같은 요청 트랜잭션으로 조립한다. */
@Service
@RequiredArgsConstructor
public class SmsTemplateService implements SmsTemplateUseCase {

    private final SmsTemplateWriter smsTemplateWriter;
    private final SmsTemplateReader smsTemplateReader;

    @Transactional
    @Override
    public SmsTemplateListResponse getTemplates(Long userId) {
        smsTemplateWriter.seedDefaultTemplatesIfNeeded(userId);
        List<SmsTemplate> activeTemplates = smsTemplateReader.findActive(userId);
        List<SmsTemplateResponse> templateResponses = activeTemplates.stream()
                .map(SmsResponseMapper::toTemplateResponse)
                .toList();
        return SmsTemplateListResponse.of(templateResponses);
    }

    @Transactional
    @Override
    public SmsTemplateResponse createTemplate(Long userId, CreateSmsTemplateCommand command) {
        return smsTemplateWriter.createTemplate(userId, command);
    }

    @Transactional
    @Override
    public SmsTemplateResponse updateTemplate(Long userId, Long smsTemplateId, UpdateSmsTemplateCommand command) {
        return smsTemplateWriter.updateTemplate(userId, smsTemplateId, command);
    }

    @Transactional
    @Override
    public void deleteTemplate(Long userId, Long smsTemplateId) {
        smsTemplateWriter.deleteTemplate(userId, smsTemplateId);
    }
}

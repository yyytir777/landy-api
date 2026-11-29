package com.landy.core.sms.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.sms.domain.entity.SmsTemplate;
import com.landy.core.sms.infra.persistence.SmsTemplateRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.sms.application.dto.CreateSmsTemplateCommand;
import com.landy.usecases.sms.application.dto.SmsTemplateResponse;
import com.landy.usecases.sms.application.dto.UpdateSmsTemplateCommand;

/** 기본 템플릿 시드와 상태 변경을 호출자의 동일 트랜잭션에 반영한다. */
@Component
@RequiredArgsConstructor
public class SmsTemplateWriter {

    private final SmsTemplateRepository smsTemplateRepository;
    private final UserRepository userRepository;
    private final SmsTemplateReader smsTemplateReader;
    private final Clock clock;

    /**
     * 입력한 템플릿 이름·본문으로 새 템플릿을 저장하고 응답에 필요한 값을 돌려준다.
     */
    public SmsTemplateResponse createTemplate(Long userId, CreateSmsTemplateCommand command) {
        SmsTemplate newTemplate = SmsTemplate.builder()
                .userId(userId)
                .name(command.name())
                .body(command.body())
                .build();
        SmsTemplate template = smsTemplateRepository.save(newTemplate);

        return SmsResponseMapper.toTemplateResponse(template);
    }

    /**
     * 소유권이 확인된 템플릿의 이름과 본문을 변경한다.
     */
    public SmsTemplateResponse updateTemplate(Long userId, Long smsTemplateId, UpdateSmsTemplateCommand command) {
        SmsTemplate template = smsTemplateReader.getAccessibleTemplate(userId, smsTemplateId);
        template.update(command.name(), command.body());
        return SmsResponseMapper.toTemplateResponse(template);
    }

    /**
     * 소유권이 확인된 템플릿에 삭제 시각을 남겨 기존 발송 이력 연결은 유지한다.
     */
    public void deleteTemplate(Long userId, Long smsTemplateId) {
        SmsTemplate template = smsTemplateReader.getAccessibleTemplate(userId, smsTemplateId);
        template.markDeleted(LocalDateTime.now(clock));
    }

    /**
     * 기본 템플릿을 아직 받은 적 없는 사용자에게만 목록을 복제하고 완료 시각을 기록한다.
     */
    public void seedDefaultTemplatesIfNeeded(Long userId) {
        User user = userRepository
                .findByUserIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.USER_NOT_FOUND));
        if (user.getSmsTemplateSeededAt() != null) {
            return;
        }

        List<SmsTemplate> templates = SmsDefaultTemplateCatalog.all().stream()
                .map(defaultTemplate -> SmsTemplate.builder()
                        .userId(userId)
                        .name(defaultTemplate.name())
                        .body(defaultTemplate.body())
                        .build())
                .toList();

        smsTemplateRepository.saveAll(templates);
        user.markSmsTemplateSeeded(LocalDateTime.now(clock));
    }
}

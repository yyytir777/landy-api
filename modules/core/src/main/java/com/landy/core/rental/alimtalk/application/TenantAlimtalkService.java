package com.landy.core.rental.alimtalk.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.alimtalk.implementation.DueAlimtalkSettingsUpdater;
import com.landy.core.rental.alimtalk.implementation.TenantAlimtalkManager;
import com.landy.usecases.rental.alimtalk.application.TenantAlimtalkUseCase;
import com.landy.usecases.rental.alimtalk.application.dto.AlimtalkPreviewResponse;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkResponse;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkBulkResponse;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkResponse;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkType;

/** 임차인 알림톡의 미리보기·발송 요청·납부일 수신 설정을 조립한다. 실제 외부 발송은 outbox 커밋 이후에 진행한다. */
@Service
@RequiredArgsConstructor
public class TenantAlimtalkService implements TenantAlimtalkUseCase {

    private final TenantAlimtalkManager tenantAlimtalkManager;
    private final DueAlimtalkSettingsUpdater dueAlimtalkSettingsUpdater;

    @Transactional(readOnly = true)
    @Override
    public AlimtalkPreviewResponse preview(Long userId, Long tenantId, ExternalAlimtalkType type) {
        return tenantAlimtalkManager.preview(userId, tenantId, type);
    }

    @Transactional
    @Override
    public SendOverdueAlimtalkResponse sendOverdue(Long userId, Long tenantId, SendOverdueAlimtalkCommand command) {
        return tenantAlimtalkManager.sendOverdue(userId, tenantId, command);
    }

    @Transactional
    @Override
    public TenantDueAlimtalkResponse updateDueAlimtalk(Long userId, Long tenantId, TenantDueAlimtalkCommand command) {
        return dueAlimtalkSettingsUpdater.updateDueAlimtalk(userId, tenantId, command);
    }

    @Transactional
    @Override
    public TenantDueAlimtalkBulkResponse updateAllDueAlimtalk(Long userId, TenantDueAlimtalkCommand command) {
        return dueAlimtalkSettingsUpdater.updateAllDueAlimtalk(userId, command);
    }
}

package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminUpdateAlimtalkTemplateCommand;
import com.landy.admin.application.readmodel.AdminAlimtalkProviderSnapshot;
import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

@Component
@RequiredArgsConstructor
public class AdminAlimtalkTemplateWriter {

    private final AdminAlimtalkReader adminAlimtalkReader;
    private final AdminAlimtalkSnapshotCodec adminAlimtalkSnapshotCodec;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /** 공급자 왕복이 끝난 설정과 승인 원본을 함께 커밋한다. */
    @Transactional
    public AdminAlimtalkTemplate update(
            AdminAlimtalkType type,
            String expectedPfId,
            String expectedTemplateId,
            AdminUpdateAlimtalkTemplateCommand command,
            AdminAlimtalkProviderSnapshot imported) {
        AdminAlimtalkTemplate template = adminAlimtalkReader.findTemplate(type);
        if (!Objects.equals(template.getPfId(), expectedPfId)
                || !Objects.equals(template.getTemplateId(), expectedTemplateId)) {
            throw AdminException.of(AdminErrorCode.TRANSIENT_CONFLICT);
        }
        template.updateConfiguration(command.pfId(), command.templateId(), command.enabled());
        if (imported != null) {
            String encoded = adminAlimtalkSnapshotCodec.write(imported);
            template.replaceSnapshot(encoded, imported.content(), LocalDateTime.now(clock));
        }
        return template;
    }

    /** 설정 ID를 바꾸지 않은 동기화에서 확정된 원본 부적합만 저장본 무효화로 반영한다. */
    @Transactional
    public void invalidate(AdminAlimtalkType type, String expectedPfId, String expectedTemplateId) {
        AdminAlimtalkTemplate template = adminAlimtalkReader.findTemplate(type);
        if (!Objects.equals(template.getPfId(), expectedPfId)
                || !Objects.equals(template.getTemplateId(), expectedTemplateId)) {
            throw AdminException.of(AdminErrorCode.TRANSIENT_CONFLICT);
        }
        template.invalidateSnapshot();
    }
}

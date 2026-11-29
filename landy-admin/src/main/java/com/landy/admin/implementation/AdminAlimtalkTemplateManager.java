package com.landy.admin.implementation;

import java.util.Objects;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminAlimtalkTemplateSummary;
import com.landy.admin.application.dto.AdminUpdateAlimtalkTemplateCommand;
import com.landy.admin.application.readmodel.AdminAlimtalkProviderSnapshot;
import com.landy.admin.application.readmodel.AdminAlimtalkRemoteTemplate;
import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.solapi.AdminSolapiTemplateClient;

/** 설정 변경과 명시적 승인 원본 갱신을 조율한다. 공급자 GET 동안 DB 트랜잭션을 유지하지 않는다. */
@Component
@RequiredArgsConstructor
public class AdminAlimtalkTemplateManager {

    private final AdminAlimtalkReader adminAlimtalkReader;
    private final AdminSolapiTemplateClient adminSolapiTemplateClient;
    private final AdminAlimtalkSnapshotCodec adminAlimtalkSnapshotCodec;
    private final AdminAlimtalkTemplateWriter adminAlimtalkTemplateWriter;

    public AdminAlimtalkTemplateSummary update(AdminAlimtalkType type, AdminUpdateAlimtalkTemplateCommand command) {
        return update(type, command, false);
    }

    public AdminAlimtalkTemplateSummary sync(AdminAlimtalkType type) {
        return update(type, new AdminUpdateAlimtalkTemplateCommand(null, null, null, null), true);
    }

    public AdminAlimtalkTemplateSummary summary(AdminAlimtalkTemplate template) {
        AdminAlimtalkProviderSnapshot snapshot =
                adminAlimtalkSnapshotCodec.read(template).orElse(null);
        return AdminAlimtalkTemplateSummary.from(template, snapshot);
    }

    private AdminAlimtalkTemplateSummary update(
            AdminAlimtalkType type, AdminUpdateAlimtalkTemplateCommand command, boolean forceSync) {
        AdminAlimtalkTemplate stored = adminAlimtalkReader.findTemplate(type);
        AdminAlimtalkProviderSnapshot snapshot =
                adminAlimtalkSnapshotCodec.read(stored).orElse(null);
        String currentBody = snapshot == null ? "" : snapshot.content();
        if (command.body() != null && !Objects.equals(command.body(), currentBody)) {
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST, "승인 본문은 직접 수정할 수 없습니다. 템플릿 동기화 API로 갱신해 주세요.");
        }
        String pfId = command.pfId() == null ? stored.getPfId() : command.pfId();
        String templateId = command.templateId() == null ? stored.getTemplateId() : command.templateId();
        boolean changedIds =
                !Objects.equals(pfId, stored.getPfId()) || !Objects.equals(templateId, stored.getTemplateId());
        AdminAlimtalkProviderSnapshot imported = null;
        if (forceSync || changedIds || snapshot == null) {
            AdminAlimtalkRemoteTemplate remote = adminSolapiTemplateClient
                    .findRemoteTemplate(templateId)
                    .orElseThrow(() -> AdminException.of(AdminErrorCode.ALIMTALK_TEMPLATE_NOT_FOUND));
            try {
                imported = adminAlimtalkSnapshotCodec.imported(pfId, templateId, remote);
            } catch (AdminException incompatible) {
                if (forceSync) {
                    adminAlimtalkTemplateWriter.invalidate(type, stored.getPfId(), stored.getTemplateId());
                }
                throw incompatible;
            }
        }
        AdminAlimtalkTemplate updated =
                adminAlimtalkTemplateWriter.update(type, stored.getPfId(), stored.getTemplateId(), command, imported);
        return summary(updated);
    }
}

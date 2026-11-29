package com.landy.admin.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminAlimtalkRemoteTemplateResponse;
import com.landy.admin.application.readmodel.AdminAlimtalkRemoteTemplate;
import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.solapi.AdminSolapiTemplateClient;

/** 공급자의 현재 승인 템플릿과 보관 본문을 함께 조회한다. */
@Component
@RequiredArgsConstructor
public class AdminAlimtalkRemoteTemplateReader {

    private final AdminAlimtalkReader alimtalkReader;
    private final AdminSolapiTemplateClient adminSolapiTemplateClient;
    private final AdminAlimtalkSnapshotCodec adminAlimtalkSnapshotCodec;

    /** 공급자의 현재 승인 템플릿과 저장된 본문을 함께 제공해 운영자가 변수와 사본 불일치를 확인하게 한다. */
    public AdminAlimtalkRemoteTemplateResponse getRemoteTemplate(AdminAlimtalkType type) {
        AdminAlimtalkTemplate stored = alimtalkReader.findTemplate(type);
        AdminAlimtalkRemoteTemplate remote = adminSolapiTemplateClient
                .findRemoteTemplate(stored.getTemplateId())
                .orElseThrow(() -> AdminException.of(AdminErrorCode.ALIMTALK_TEMPLATE_NOT_FOUND));
        com.landy.admin.application.readmodel.AdminAlimtalkProviderSnapshot snapshot =
                adminAlimtalkSnapshotCodec.read(stored).orElse(null);
        return AdminAlimtalkRemoteTemplateResponse.of(
                type,
                remote,
                snapshot == null ? "" : snapshot.content(),
                snapshot == null ? null : snapshot.emphasizeTitle());
    }
}

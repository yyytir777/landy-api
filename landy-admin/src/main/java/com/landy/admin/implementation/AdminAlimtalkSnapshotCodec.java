package com.landy.admin.implementation;

import java.util.Optional;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

import com.landy.admin.application.readmodel.AdminAlimtalkProviderSnapshot;
import com.landy.admin.application.readmodel.AdminAlimtalkRemoteTemplate;
import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;

/** 승인 원본의 선택 필드만 저장하고 행의 설정과 일치하는 저장본만 읽는다. */
@Component
@RequiredArgsConstructor
public class AdminAlimtalkSnapshotCodec {

    private final ObjectMapper objectMapper;

    public Optional<AdminAlimtalkProviderSnapshot> read(AdminAlimtalkTemplate template) {
        if (template.getProviderSnapshot() == null || template.getSyncedAt() == null) return Optional.empty();
        try {
            AdminAlimtalkProviderSnapshot snapshot =
                    objectMapper.readValue(template.getProviderSnapshot(), AdminAlimtalkProviderSnapshot.class);
            return snapshot.matches(template.getPfId(), template.getTemplateId()) && snapshot.supported()
                    ? Optional.of(snapshot)
                    : Optional.empty();
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public AdminAlimtalkProviderSnapshot imported(String pfId, String templateId, AdminAlimtalkRemoteTemplate remote) {
        AdminAlimtalkProviderSnapshot snapshot = remote.snapshot();
        if (!snapshot.matches(pfId, templateId))
            throw AdminException.of(AdminErrorCode.INVALID_REQUEST, "공급자 템플릿의 채널·템플릿 ID가 설정과 일치하지 않습니다.");
        if (!snapshot.supported())
            throw AdminException.of(
                    AdminErrorCode.INVALID_REQUEST, "본문이 있는 기본형(NONE)과 제목·보조 문구가 있는 강조형(TEXT)만 동기화할 수 있습니다.");
        return snapshot;
    }

    public String write(AdminAlimtalkProviderSnapshot snapshot) {
        return objectMapper.writeValueAsString(snapshot);
    }
}

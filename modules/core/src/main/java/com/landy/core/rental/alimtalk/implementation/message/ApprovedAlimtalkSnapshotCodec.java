package com.landy.core.rental.alimtalk.implementation.message;

import java.util.Optional;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import com.landy.core.rental.alimtalk.application.message.ApprovedAlimtalkSnapshot;

/** provider 조회 없이 관리자 저장 스냅샷의 형식·승인·식별자와 지원 형태를 검증한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ApprovedAlimtalkSnapshotCodec {

    private final ObjectMapper objectMapper;

    public Optional<ApprovedAlimtalkSnapshot> findSendable(String json, String pfId, String templateId) {
        if (json == null || json.isBlank()) return Optional.empty();
        try {
            ApprovedAlimtalkSnapshot snapshot = objectMapper
                    .readerFor(ApprovedAlimtalkSnapshot.class)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(json);
            return snapshot.isSendableFor(pfId, templateId) ? Optional.of(snapshot) : Optional.empty();
        } catch (RuntimeException exception) {
            log.warn("알림톡 승인 스냅샷 해석 실패: exceptionType={}", exception.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}

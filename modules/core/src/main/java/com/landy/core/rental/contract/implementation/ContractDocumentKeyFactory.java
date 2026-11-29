package com.landy.core.rental.contract.implementation;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.landy.core.rental.contract.infra.s3.ContractDocumentPrefix;

/**
 * 원본, 문서 경로, review draft의 S3 key 규칙을 한 곳에서 만든다. worker 실행별 산출물 경로는 문서 경로 아래에 두며
 * 그 규칙은 contract-ocr가 소유한다.
 */
@Component
public class ContractDocumentKeyFactory {

    /** 업로드 원본이 사용자·작업·문서·파일별로 분리되도록 기존 S3 키 규칙을 만든다. */
    public String originalSource(Long userId, String jobId, String documentId, String sourceId) {
        return "temporary/users/%d/jobs/%s/documents/%s/sources/%s/original"
                .formatted(userId, jobId, documentId, sourceId);
    }

    /** 문서에 속한 원본과 산출물을 함께 보존·삭제할 수 있는 S3 경로 범위를 만든다. */
    public String documentPrefix(Long userId, String jobId, String documentId) {
        return "temporary/users/%d/jobs/%s/documents/%s/".formatted(userId, jobId, documentId);
    }

    /** 삭제 대상이 정해진 문서 경로 형식인지 검증하고 소유자·작업·문서 식별자를 복원한다. 형식이 다르거나 정규화 결과가 달라지면 대상에서 제외한다. */
    public Optional<ContractDocumentPrefix> parseDocumentPrefix(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return Optional.empty();
        }
        String[] segments = prefix.split("/", -1);
        if (segments.length != 8
                || !"temporary".equals(segments[0])
                || !"users".equals(segments[1])
                || !"jobs".equals(segments[3])
                || !"documents".equals(segments[5])
                || !segments[7].isEmpty()) {
            return Optional.empty();
        }
        try {
            Long userId = Long.valueOf(segments[2]);
            String jobId = UUID.fromString(segments[4]).toString();
            String documentId = UUID.fromString(segments[6]).toString();
            ContractDocumentPrefix parsed = new ContractDocumentPrefix(userId, jobId, documentId);
            return documentPrefix(userId, jobId, documentId).equals(prefix) ? Optional.of(parsed) : Optional.empty();
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    /** 검수 수정본을 revision과 체크섬으로 구분해 기존 파일을 덮어쓰지 않는 경로를 만든다. */
    public String reviewDraft(String documentPrefix, int revision, String checksumHex) {
        return documentPrefix + "review/revisions/%d/%s.json".formatted(revision, checksumHex);
    }
}

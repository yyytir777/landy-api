package com.landy.contractocr.infra.s3;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * 계약서 문서 경로, 관리자 검수 draft, worker 실행별 산출물의 S3 key 규칙이다.
 *
 * <p>문서 경로와 검수 draft key는 사용자 경로(core {@code ContractDocumentKeyFactory})와, 실행별 산출물 key는 배포된 Lambda
 * worker와 공유하는 저장 계약이다. 사용자 경로가 이 경로 아래의 원본을 보존·삭제하고 SQL로 작업 키를 다시 만들어 비교하므로
 * 형식을 한 글자도 바꾸지 않는다. 산출물은 문서 경로 아래에 두어 문서 삭제의 prefix 회수 대상에 함께 포함된다.
 */
@Component
public class ContractOcrKeyFactory {

    /** 문서에 속한 원본과 산출물을 함께 보존·삭제할 수 있는 S3 경로 범위를 만든다. */
    public String documentPrefix(Long userId, String jobId, String documentId) {
        return "temporary/users/%d/jobs/%s/documents/%s/".formatted(userId, jobId, documentId);
    }

    /**
     * 삭제 대상이 정해진 문서 경로 형식인지 검증하고 소유자·작업·문서 식별자를 복원한다. 조각이 정확히 8개이고 마지막이 비어
     * 있어야 하며, 소유자는 숫자, 작업·문서는 UUID이고 다시 만든 경로가 입력과 같아야 한다. 그렇지 않으면 대상에서 제외한다.
     */
    public Optional<ContractOcrDocumentPrefix> parseDocumentPrefix(String prefix) {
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
            ContractOcrDocumentPrefix parsed = new ContractOcrDocumentPrefix(userId, jobId, documentId);
            return documentPrefix(userId, jobId, documentId).equals(prefix) ? Optional.of(parsed) : Optional.empty();
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    /** 검수 수정본을 revision과 소문자 hex 체크섬으로 구분해 기존 파일을 덮어쓰지 않는 경로를 만든다. */
    public String reviewDraft(String documentPrefix, int revision, String checksumHex) {
        return documentPrefix + "review/revisions/%d/%s.json".formatted(revision, checksumHex);
    }

    /** 재시도마다 산출물이 섞이지 않도록 문서 경로 아래에 실행별 경로를 만든다. */
    public String attemptPrefix(Long userId, String jobId, String documentId, String attemptId) {
        return documentPrefix(userId, jobId, documentId) + "attempts/%s/".formatted(attemptId);
    }

    /** 실행별 추출 텍스트 저장 위치를 만든다. */
    public String transcript(Long userId, String jobId, String documentId, String attemptId) {
        return attemptPrefix(userId, jobId, documentId, attemptId) + "ocr/transcript.txt";
    }

    /** 원본 파일과 페이지 번호를 포함해 같은 실행의 정규화 이미지가 덮어써지지 않게 한다. */
    public String normalizedPage(
            Long userId, String jobId, String documentId, String attemptId, String sourceId, int pageIndex) {
        return attemptPrefix(userId, jobId, documentId, attemptId)
                + "ocr/pages/%s/%d.jpg".formatted(sourceId, pageIndex);
    }

    /** 실행별 분석 draft 저장 위치를 만든다. */
    public String llmDraft(Long userId, String jobId, String documentId, String attemptId) {
        return attemptPrefix(userId, jobId, documentId, attemptId) + "llm/draft.json";
    }
}

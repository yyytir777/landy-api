package com.landy.contractocr.infra.s3;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectTaggingRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.Tag;
import software.amazon.awssdk.services.s3.model.Tagging;

import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.global.exception.ContractDraftArtifactInvalidException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/**
 * 검증·확정된 계약서 artifact의 S3 태그를 보존(stored) 하나로 바꾼다.
 *
 * <p>사용자 경로(core)와 같은 outbox 행을 처리하므로 규칙을 core와 같게 둔다: 참조마다 세 값을 검증하고, key·version으로 중복을
 * 빼되 순서를 지키며, 이미 사라진 객체(NoSuchKey·NoSuchVersion)는 성공으로 본다. 그 밖의 S3·client 오류는 일시적 저장소 장애다.
 */
@Component
public class ContractOcrRetentionTagger {

    private final S3Client s3Client;
    private final ContractOcrS3Properties properties;
    private final Tag storedTag;

    public ContractOcrRetentionTagger(ContractOcrAwsClients awsClients, ContractOcrS3Properties properties) {
        this.s3Client = awsClients.s3();
        this.properties = properties;
        this.storedTag = parseTag(properties.getStoredTag());
    }

    public void markStored(List<ContractOcrArtifactReference> references) {
        Map<String, ContractOcrArtifactReference> uniqueReferences = new LinkedHashMap<>();
        for (ContractOcrArtifactReference reference : references) {
            validateReference(reference);
            uniqueReferences.putIfAbsent(reference.key() + "\n" + reference.versionId(), reference);
        }
        try {
            for (ContractOcrArtifactReference reference : uniqueReferences.values()) {
                try {
                    s3Client.putObjectTagging(PutObjectTaggingRequest.builder()
                            .bucket(properties.getBucket())
                            .key(reference.key())
                            .versionId(reference.versionId())
                            .tagging(Tagging.builder().tagSet(storedTag).build())
                            .build());
                } catch (S3Exception exception) {
                    // 삭제 purge가 버전을 물리 삭제한 뒤 승격이 재시도되면 NoSuchKey·NoSuchVersion이 난다. 사라진 객체는
                    // 보존할 대상이 없으므로 성공으로 보고 outbox 무한 재시도를 막는다. 그 밖의 404는 실패로 전파한다.
                    if (!isObjectGone(exception)) {
                        throw exception;
                    }
                }
            }
        } catch (S3Exception | SdkClientException exception) {
            Duration retryAfter = properties.getCommitRetryAfter();
            throw new ContractStorageUnavailableException(retryAfter, exception);
        }
    }

    private boolean isObjectGone(S3Exception exception) {
        if (exception.awsErrorDetails() == null) {
            return false;
        }
        String errorCode = exception.awsErrorDetails().errorCode();
        return "NoSuchKey".equals(errorCode) || "NoSuchVersion".equals(errorCode);
    }

    private void validateReference(ContractOcrArtifactReference reference) {
        if (reference == null
                || reference.key() == null
                || reference.key().isBlank()
                || reference.versionId() == null
                || reference.versionId().isBlank()
                || reference.checksumSha256() == null
                || reference.checksumSha256().isBlank()) {
            throw new ContractDraftArtifactInvalidException(ContractOcrFailureType.DRAFT_SCHEMA_INVALID);
        }
    }

    private Tag parseTag(String serializedTag) {
        String[] parts = serializedTag.split("=", 2);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            throw new IllegalArgumentException("contract-ocr.s3.stored-tag 형식은 key=value여야 합니다.");
        }
        return Tag.builder().key(parts[0]).value(parts[1]).build();
    }
}

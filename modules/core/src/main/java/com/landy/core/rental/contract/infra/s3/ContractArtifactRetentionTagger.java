package com.landy.core.rental.contract.infra.s3;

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

import com.landy.core.rental.contract.application.ContractDraftArtifactInvalidException;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.type.ContractFailureType;
import com.landy.usecases.rental.contract.application.ContractStorageUnavailableException;

/**
 * 검증 완료된 OCR/LLM artifact의 S3 tag를 stored retention으로 전환한다.
 */
@Component
public class ContractArtifactRetentionTagger {

    private final S3Client s3Client;
    private final ContractS3Properties properties;
    private final Tag storedTag;

    public ContractArtifactRetentionTagger(S3Client s3Client, ContractS3Properties properties) {
        this.s3Client = s3Client;
        this.properties = properties;
        this.storedTag = parseTag(properties.getStoredTag());
    }

    public void markStored(List<ContractArtifactReference> references) {
        Map<String, ContractArtifactReference> uniqueReferences = new LinkedHashMap<>();
        for (ContractArtifactReference reference : references) {
            validateReference(reference);
            uniqueReferences.putIfAbsent(reference.key() + "\n" + reference.versionId(), reference);
        }
        try {
            for (ContractArtifactReference reference : uniqueReferences.values()) {
                try {
                    s3Client.putObjectTagging(PutObjectTaggingRequest.builder()
                            .bucket(properties.getBucket())
                            .key(reference.key())
                            .versionId(reference.versionId())
                            .tagging(Tagging.builder().tagSet(storedTag).build())
                            .build());
                } catch (S3Exception exception) {
                    // 삭제 purge(개별 삭제·탈퇴)가 버전을 물리 삭제한 뒤 승격이 재시도되면 키 기준 NoSuchKey,
                    // 버전 지정 요청 기준 NoSuchVersion이 난다. 사라진 객체는 보존 태깅 대상이 없으므로
                    // 성공으로 간주해 outbox 무한 재시도를 막는다. 그 외 404(NoSuchBucket 등)는 실패로 전파한다.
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

    private void validateReference(ContractArtifactReference reference) {
        if (reference == null
                || reference.key() == null
                || reference.key().isBlank()
                || reference.versionId() == null
                || reference.versionId().isBlank()
                || reference.checksumSha256() == null
                || reference.checksumSha256().isBlank()) {
            throw new ContractDraftArtifactInvalidException(ContractFailureType.DRAFT_SCHEMA_INVALID);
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

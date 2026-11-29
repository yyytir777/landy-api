package com.landy.contractocr.infra.s3;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Component;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;

import com.landy.contractocr.application.ContractOcrArtifactScope;
import com.landy.contractocr.application.ContractOcrArtifactVerifier;
import com.landy.contractocr.application.ContractOcrNormalizedPageArtifact;
import com.landy.contractocr.application.ContractOcrSourceRef;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/**
 * callback으로 받은 S3 산출물 참조가 실행 범위의 예상 key, version, checksum, KMS 조건을 만족하는지 검증한다.
 * 계약서 bucket·KMS와 draft 크기 제한은 사용자 경로(core)와 같은 설정 키를 읽는다.
 */
@Component
public class ContractOcrArtifactReferenceVerifier implements ContractOcrArtifactVerifier {

    private static final String TRANSCRIPT_CONTENT_TYPE = "text/plain";
    private static final String NORMALIZED_IMAGE_CONTENT_TYPE = "image/jpeg";
    private static final String DRAFT_CONTENT_TYPE = "application/json";

    private final S3Client s3Client;
    private final ContractOcrS3Properties s3Properties;
    private final ContractOcrArtifactProperties artifactProperties;
    private final ContractOcrKeyFactory keyFactory;

    public ContractOcrArtifactReferenceVerifier(
            ContractOcrAwsClients awsClients,
            ContractOcrS3Properties s3Properties,
            ContractOcrArtifactProperties artifactProperties,
            ContractOcrKeyFactory keyFactory) {
        this.s3Client = awsClients.s3();
        this.s3Properties = s3Properties;
        this.artifactProperties = artifactProperties;
        this.keyFactory = keyFactory;
    }

    @Override
    public void verifyTextExtraction(
            ContractOcrArtifactScope scope,
            ContractOcrArtifactReference transcript,
            List<ContractOcrNormalizedPageArtifact> normalizedPages) {
        String expectedTranscriptKey =
                keyFactory.transcript(scope.userId(), scope.jobId(), scope.documentId(), scope.attemptId());
        verifyReference(
                transcript, expectedTranscriptKey, TRANSCRIPT_CONTENT_TYPE, artifactProperties.getTranscriptMaxBytes());

        Map<String, ContractOcrSourceRef> sourcesById = new HashMap<>();
        scope.sources().forEach(source -> sourcesById.put(source.sourceId(), source));
        if (normalizedPages.size() != sourcesById.size()) {
            throw invalidArtifact();
        }
        Map<String, ContractOcrNormalizedPageArtifact> pagesBySourceId = new HashMap<>();
        for (ContractOcrNormalizedPageArtifact page : normalizedPages) {
            ContractOcrSourceRef source = sourcesById.get(page.sourceId());
            if (source == null
                    || page.pageIndex() != source.sourceIndex()
                    || pagesBySourceId.putIfAbsent(page.sourceId(), page) != null) {
                throw invalidArtifact();
            }
            String expectedPageKey = keyFactory.normalizedPage(
                    scope.userId(),
                    scope.jobId(),
                    scope.documentId(),
                    scope.attemptId(),
                    page.sourceId(),
                    page.pageIndex());
            verifyReference(
                    page.artifact(),
                    expectedPageKey,
                    NORMALIZED_IMAGE_CONTENT_TYPE,
                    artifactProperties.getNormalizedImageMaxBytes());
        }
    }

    @Override
    public void verifyLlm(ContractOcrArtifactScope scope, ContractOcrArtifactReference draft) {
        String expectedDraftKey =
                keyFactory.llmDraft(scope.userId(), scope.jobId(), scope.documentId(), scope.attemptId());
        verifyReference(draft, expectedDraftKey, DRAFT_CONTENT_TYPE, artifactProperties.getDraftMaxBytes());
    }

    private void verifyReference(
            ContractOcrArtifactReference reference, String expectedKey, String expectedContentType, long maxBytes) {
        if (reference == null
                || !Objects.equals(reference.key(), expectedKey)
                || reference.versionId() == null
                || reference.versionId().isBlank()
                || reference.checksumSha256() == null
                || reference.checksumSha256().isBlank()) {
            throw invalidArtifact();
        }
        try {
            HeadObjectResponse response = s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(s3Properties.getBucket())
                    .key(reference.key())
                    .versionId(reference.versionId())
                    .checksumMode(ChecksumMode.ENABLED)
                    .build());
            if (!Objects.equals(response.versionId(), reference.versionId())
                    || !Objects.equals(response.checksumSHA256(), reference.checksumSha256())
                    || !Objects.equals(response.contentType(), expectedContentType)
                    || response.contentLength() == null
                    || response.contentLength() <= 0
                    || response.contentLength() > maxBytes
                    || response.serverSideEncryption() != ServerSideEncryption.AWS_KMS
                    || !Objects.equals(response.ssekmsKeyId(), s3Properties.getKmsKeyId())) {
                throw invalidArtifact();
            }
        } catch (S3Exception exception) {
            if (exception.statusCode() < 500 && exception.statusCode() != 429) {
                throw invalidArtifact();
            }
            throw unavailable(exception);
        } catch (SdkClientException exception) {
            throw unavailable(exception);
        }
    }

    private ContractOcrException invalidArtifact() {
        return ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_ARTIFACT_INVALID);
    }

    private ContractStorageUnavailableException unavailable(Throwable cause) {
        Duration retryAfter = s3Properties.getCommitRetryAfter();
        return new ContractStorageUnavailableException(retryAfter, cause);
    }
}

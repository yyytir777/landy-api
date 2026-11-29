package com.landy.contractocr.infra.s3;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import org.springframework.stereotype.Component;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumAlgorithm;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;

import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrPreparedDraftArtifact;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/**
 * 관리자가 확정한 draft를 검증한 뒤 검수 revision artifact로 S3에 저장한다.
 *
 * <p>사용자 경로(core)가 같은 객체를 엄격하게 읽고 Lambda와 같은 schema를 공유하므로 직렬화·checksum·객체 속성을 core와 같게
 * 둔다: Boot 매퍼의 {@code ContractOcrDraftArtifact} 직렬화 바이트, SHA-256(base64·소문자 hex), JSON content type, KMS 암호화,
 * 임시 보존 태그, 덮어쓰기 금지({@code If-None-Match: *}). 같은 key가 이미 있으면 같은 내용일 때만 그 객체를 재사용한다.
 */
@Component
public class ContractOcrDraftArtifactWriter {

    private static final String DRAFT_CONTENT_TYPE = "application/json";
    private static final int PRECONDITION_FAILED = 412;

    private final S3Client s3Client;
    private final ContractOcrS3Properties s3Properties;
    private final ContractOcrArtifactProperties artifactProperties;
    private final ContractOcrKeyFactory keyFactory;
    private final Validator validator;
    private final ObjectWriter draftWriter;

    public ContractOcrDraftArtifactWriter(
            ContractOcrAwsClients awsClients,
            ContractOcrS3Properties s3Properties,
            ContractOcrArtifactProperties artifactProperties,
            ContractOcrKeyFactory keyFactory,
            Validator validator,
            ObjectMapper objectMapper) {
        this.s3Client = awsClients.s3();
        this.s3Properties = s3Properties;
        this.artifactProperties = artifactProperties;
        this.keyFactory = keyFactory;
        this.validator = validator;
        this.draftWriter = objectMapper.writerFor(ContractOcrDraftArtifact.class);
    }

    /** draft를 검증하고 저장할 바이트와 checksum을 만든다. 검증 실패·빈 본문·크기 초과는 초안 값 오류다. */
    public ContractOcrPreparedDraftArtifact prepare(ContractOcrDraftArtifact artifact) {
        validateArtifact(artifact);
        try {
            byte[] bytes = draftWriter.writeValueAsBytes(artifact);
            if (bytes.length <= 0 || bytes.length > artifactProperties.getDraftMaxBytes()) {
                throw invalidDraft();
            }
            byte[] checksum = sha256(bytes);
            return new ContractOcrPreparedDraftArtifact(
                    artifact,
                    bytes,
                    Base64.getEncoder().encodeToString(checksum),
                    HexFormat.of().formatHex(checksum));
        } catch (JacksonException exception) {
            throw invalidDraft();
        }
    }

    /** 문서 경로 아래 revision·checksum key에 준비한 draft를 쓰고 고정 참조를 돌려준다. */
    public ContractOcrArtifactReference write(
            String documentPrefix, int revision, ContractOcrPreparedDraftArtifact prepared) {
        if (documentPrefix == null
                || documentPrefix.isBlank()
                || !documentPrefix.endsWith("/")
                || revision < 1
                || prepared == null) {
            throw invalidDraft();
        }
        String draftKey = keyFactory.reviewDraft(documentPrefix, revision, prepared.checksumHex());
        return put(draftKey, prepared);
    }

    private ContractOcrArtifactReference put(String key, ContractOcrPreparedDraftArtifact prepared) {
        byte[] bytes = prepared.bytes();
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(s3Properties.getBucket())
                .key(key)
                .contentType(DRAFT_CONTENT_TYPE)
                .contentLength((long) bytes.length)
                .checksumAlgorithm(ChecksumAlgorithm.SHA256)
                .checksumSHA256(prepared.checksumSha256())
                .serverSideEncryption(ServerSideEncryption.AWS_KMS)
                .ssekmsKeyId(s3Properties.getKmsKeyId())
                .tagging(s3Properties.getTemporaryTag())
                .ifNoneMatch("*")
                .build();
        try {
            PutObjectResponse response = s3Client.putObject(request, RequestBody.fromBytes(bytes));
            if (response.versionId() == null
                    || response.versionId().isBlank()
                    || !Objects.equals(response.checksumSHA256(), prepared.checksumSha256())) {
                throw invalidDraft();
            }
            return new ContractOcrArtifactReference(key, response.versionId(), prepared.checksumSha256());
        } catch (S3Exception exception) {
            if (exception.statusCode() == PRECONDITION_FAILED) {
                return resolveExisting(key, prepared);
            }
            throw mapStorageException(exception);
        } catch (SdkClientException exception) {
            throw unavailable(exception);
        }
    }

    private ContractOcrArtifactReference resolveExisting(String key, ContractOcrPreparedDraftArtifact prepared) {
        try {
            HeadObjectResponse existing = s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(s3Properties.getBucket())
                    .key(key)
                    .checksumMode(ChecksumMode.ENABLED)
                    .build());
            if (existing.versionId() == null
                    || existing.versionId().isBlank()
                    || !Objects.equals(existing.checksumSHA256(), prepared.checksumSha256())
                    || !Objects.equals(existing.contentType(), DRAFT_CONTENT_TYPE)
                    || !Objects.equals(existing.contentLength(), (long) prepared.bytes().length)
                    || existing.serverSideEncryption() != ServerSideEncryption.AWS_KMS
                    || !Objects.equals(existing.ssekmsKeyId(), s3Properties.getKmsKeyId())) {
                throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DRAFT_REVISION_CONFLICT);
            }
            return new ContractOcrArtifactReference(key, existing.versionId(), prepared.checksumSha256());
        } catch (S3Exception exception) {
            throw mapStorageException(exception);
        } catch (SdkClientException exception) {
            throw unavailable(exception);
        }
    }

    private void validateArtifact(ContractOcrDraftArtifact artifact) {
        if (artifact == null) {
            throw invalidDraft();
        }
        Set<ConstraintViolation<ContractOcrDraftArtifact>> violations = validator.validate(artifact);
        if (!violations.isEmpty() || artifact.values().hasInvalidContractPeriod()) {
            throw invalidDraft();
        }
    }

    private byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm을 사용할 수 없습니다.", exception);
        }
    }

    private RuntimeException mapStorageException(S3Exception exception) {
        if (exception.statusCode() >= 500 || exception.statusCode() == 429) {
            return unavailable(exception);
        }
        return invalidDraft();
    }

    private ContractOcrException invalidDraft() {
        return ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DRAFT_INVALID);
    }

    private ContractStorageUnavailableException unavailable(Throwable cause) {
        Duration retryAfter = s3Properties.getCommitRetryAfter();
        return new ContractStorageUnavailableException(retryAfter, cause);
    }
}

package com.landy.core.rental.contract.infra.s3;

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

import com.landy.core.rental.contract.application.ContractDraftWriter;
import com.landy.core.rental.contract.application.ContractPreparedDraftArtifact;
import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.implementation.ContractDocumentKeyFactory;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractStorageUnavailableException;

/**
 * 사용자가 수정한 draft를 검증한 뒤 review revision artifact로 S3에 저장한다.
 */
@Component
public class ContractDraftArtifactWriter implements ContractDraftWriter {

    private static final String DRAFT_CONTENT_TYPE = "application/json";
    private static final int PRECONDITION_FAILED = 412;

    private final S3Client s3Client;
    private final ContractS3Properties s3Properties;
    private final ContractArtifactProperties artifactProperties;
    private final ContractDocumentKeyFactory keyFactory;
    private final Validator validator;
    private final ObjectWriter draftWriter;

    public ContractDraftArtifactWriter(
            S3Client s3Client,
            ContractS3Properties s3Properties,
            ContractArtifactProperties artifactProperties,
            ContractDocumentKeyFactory keyFactory,
            Validator validator,
            ObjectMapper objectMapper) {
        this.s3Client = s3Client;
        this.s3Properties = s3Properties;
        this.artifactProperties = artifactProperties;
        this.keyFactory = keyFactory;
        this.validator = validator;
        this.draftWriter = objectMapper.writerFor(ContractDraftArtifact.class);
    }

    public ContractPreparedDraftArtifact prepare(ContractDraftArtifact artifact) {
        validateArtifact(artifact);
        try {
            byte[] bytes = draftWriter.writeValueAsBytes(artifact);
            if (bytes.length <= 0 || bytes.length > artifactProperties.getDraftMaxBytes()) {
                throw invalidDraft();
            }
            byte[] checksum = sha256(bytes);
            return new ContractPreparedDraftArtifact(
                    artifact,
                    bytes,
                    Base64.getEncoder().encodeToString(checksum),
                    HexFormat.of().formatHex(checksum));
        } catch (JacksonException exception) {
            throw invalidDraft();
        }
    }

    public ContractArtifactReference write(
            String documentPrefix, int revision, ContractPreparedDraftArtifact prepared) {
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

    private ContractArtifactReference put(String key, ContractPreparedDraftArtifact prepared) {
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
            return new ContractArtifactReference(key, response.versionId(), prepared.checksumSha256());
        } catch (S3Exception exception) {
            if (exception.statusCode() == PRECONDITION_FAILED) {
                return resolveExisting(key, prepared);
            }
            throw mapStorageException(exception);
        } catch (SdkClientException exception) {
            throw unavailable(exception);
        }
    }

    private ContractArtifactReference resolveExisting(String key, ContractPreparedDraftArtifact prepared) {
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
                throw BusinessException.of(ErrorCode.CONTRACT_OCR_DRAFT_REVISION_CONFLICT);
            }
            return new ContractArtifactReference(key, existing.versionId(), prepared.checksumSha256());
        } catch (S3Exception exception) {
            throw mapStorageException(exception);
        } catch (SdkClientException exception) {
            throw unavailable(exception);
        }
    }

    private void validateArtifact(ContractDraftArtifact artifact) {
        if (artifact == null) {
            throw invalidDraft();
        }
        Set<ConstraintViolation<ContractDraftArtifact>> violations = validator.validate(artifact);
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

    private BusinessException invalidDraft() {
        return BusinessException.of(ErrorCode.CONTRACT_OCR_DRAFT_INVALID);
    }

    private ContractStorageUnavailableException unavailable(Throwable cause) {
        Duration retryAfter = s3Properties.getCommitRetryAfter();
        return new ContractStorageUnavailableException(retryAfter, cause);
    }
}

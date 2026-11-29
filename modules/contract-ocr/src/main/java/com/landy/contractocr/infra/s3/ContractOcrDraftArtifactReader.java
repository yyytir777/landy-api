package com.landy.contractocr.infra.s3;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import org.springframework.stereotype.Component;

import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.global.exception.ContractDraftArtifactInvalidException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/**
 * S3 draft artifact를 고정된 version으로 읽고 JSON schema와 업무 규칙을 검증한다.
 *
 * <p>사용자 경로(core)와 같은 엄격한 reader다: 모르는 키·뒤따르는 토큰은 거절하고, 청구 조건 도입 이전 revision처럼 빠진 키는
 * 누락 값으로 보존한다. 응답의 version·checksum·content type·길이·KMS 암호화가 참조와 다르면 schema 오류다. S3 4xx(429 제외)는
 * schema 오류, 5xx·429·client 오류는 일시적 저장소 장애로 구분한다.
 */
@Component
public class ContractOcrDraftArtifactReader {

    private static final String DRAFT_CONTENT_TYPE = "application/json";

    private final S3Client s3Client;
    private final ContractOcrS3Properties s3Properties;
    private final ContractOcrArtifactProperties artifactProperties;
    private final Validator validator;
    private final ObjectReader draftReader;
    private final ObjectMapper objectMapper;

    public ContractOcrDraftArtifactReader(
            ContractOcrAwsClients awsClients,
            ContractOcrS3Properties s3Properties,
            ContractOcrArtifactProperties artifactProperties,
            Validator validator,
            ObjectMapper objectMapper) {
        this.s3Client = awsClients.s3();
        this.s3Properties = s3Properties;
        this.artifactProperties = artifactProperties;
        this.validator = validator;
        this.objectMapper = objectMapper;
        // maintenanceFee·billingTiming 도입 이전 revision에는 해당 key가 없다. 누락 필드는 nullable로 보존해 "누락"과
        // 명시 PREPAID를 구분하고, draft 병합·임차인 등록 경계에서 호환값을 확정하므로 missing creator property를 실패로 보지 않는다.
        this.draftReader = objectMapper
                .readerFor(ContractOcrDraftArtifact.class)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .without(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
    }

    public ContractOcrDraftArtifact read(ContractOcrArtifactReference reference) {
        if (reference == null
                || reference.key() == null
                || reference.key().isBlank()
                || reference.versionId() == null
                || reference.versionId().isBlank()
                || reference.checksumSha256() == null
                || reference.checksumSha256().isBlank()) {
            throw schemaInvalid();
        }
        try {
            ResponseBytes<GetObjectResponse> object = s3Client.getObject(
                    GetObjectRequest.builder()
                            .bucket(s3Properties.getBucket())
                            .key(reference.key())
                            .versionId(reference.versionId())
                            .checksumMode(ChecksumMode.ENABLED)
                            .build(),
                    ResponseTransformer.toBytes());
            validateResponse(reference, object);
            byte[] draftBytes = object.asByteArray();
            ContractOcrDraftArtifact draft = draftReader.readValue(
                    com.landy.contractocr.infra.serialization.ContractOcrLegacyBillingJson.canonicalDraft(
                            objectMapper, draftBytes));
            validateDraft(draft);
            return draft;
        } catch (S3Exception exception) {
            if (exception.statusCode() < 500 && exception.statusCode() != 429) {
                throw schemaInvalid();
            }
            throw unavailable(exception);
        } catch (SdkClientException exception) {
            throw unavailable(exception);
        } catch (JacksonException exception) {
            throw new ContractDraftArtifactInvalidException(ContractOcrFailureType.DRAFT_SCHEMA_INVALID, exception);
        }
    }

    private void validateResponse(
            ContractOcrArtifactReference reference, ResponseBytes<GetObjectResponse> responseBytes) {
        GetObjectResponse response = responseBytes.response();
        long maxBytes = artifactProperties.getDraftMaxBytes();
        if (!Objects.equals(response.versionId(), reference.versionId())
                || !Objects.equals(response.checksumSHA256(), reference.checksumSha256())
                || !Objects.equals(response.contentType(), DRAFT_CONTENT_TYPE)
                || response.contentLength() == null
                || response.contentLength() <= 0
                || response.contentLength() > maxBytes
                || responseBytes.asByteArray().length != response.contentLength()
                || response.serverSideEncryption() != ServerSideEncryption.AWS_KMS
                || !Objects.equals(response.ssekmsKeyId(), s3Properties.getKmsKeyId())) {
            throw schemaInvalid();
        }
    }

    private void validateDraft(ContractOcrDraftArtifact draft) {
        Set<ConstraintViolation<ContractOcrDraftArtifact>> violations = validator.validate(draft);
        if (!violations.isEmpty()) {
            throw schemaInvalid();
        }
        if (draft.values().hasInvalidContractPeriod()) {
            throw new ContractDraftArtifactInvalidException(ContractOcrFailureType.DRAFT_BUSINESS_INVALID);
        }
    }

    private ContractDraftArtifactInvalidException schemaInvalid() {
        return new ContractDraftArtifactInvalidException(ContractOcrFailureType.DRAFT_SCHEMA_INVALID);
    }

    private ContractStorageUnavailableException unavailable(Throwable cause) {
        Duration retryAfter = s3Properties.getCommitRetryAfter();
        return new ContractStorageUnavailableException(retryAfter, cause);
    }
}

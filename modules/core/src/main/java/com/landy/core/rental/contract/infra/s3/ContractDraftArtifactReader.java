package com.landy.core.rental.contract.infra.s3;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

import com.landy.core.rental.contract.application.ContractDraftArtifactInvalidException;
import com.landy.core.rental.contract.application.ContractDraftReader;
import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.core.rental.contract.domain.entity.ContractArtifactReference;
import com.landy.core.rental.contract.domain.type.ContractFailureType;
import com.landy.core.rental.contract.infra.serialization.LegacyContractBillingFormat;
import com.landy.usecases.rental.contract.application.ContractStorageUnavailableException;

/**
 * S3 draft artifact를 읽고 JSON schema와 business rule을 검증한다.
 */
@Component
public class ContractDraftArtifactReader implements ContractDraftReader {

    private static final String DRAFT_CONTENT_TYPE = "application/json";

    private final S3Client s3Client;
    private final ContractS3Properties s3Properties;
    private final ContractArtifactProperties artifactProperties;
    private final Validator validator;
    private final ObjectReader draftReader;
    private final ObjectReader treeReader;
    private final ObjectMapper objectMapper;

    public ContractDraftArtifactReader(
            S3Client s3Client,
            ContractS3Properties s3Properties,
            ContractArtifactProperties artifactProperties,
            Validator validator,
            ObjectMapper objectMapper) {
        this.s3Client = s3Client;
        this.s3Properties = s3Properties;
        this.artifactProperties = artifactProperties;
        this.validator = validator;
        this.objectMapper = objectMapper;
        this.treeReader = objectMapper.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        // maintenanceFee·billingTiming 도입 이전 revision에는 해당 key가 없다. 누락 필드는 nullable로
        // 보존해 RN 수정 요청의 "누락"과 명시 PREPAID를 구분하고, draft 병합·Tenant 등록 경계에서
        // 호환값을 확정하므로 missing creator property를 실패로 보지 않는다.
        this.draftReader = objectMapper
                .readerFor(ContractDraftArtifact.class)
                .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .without(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES);
    }

    public ContractDraftArtifact read(ContractArtifactReference reference) {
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
            JsonNode tree = treeReader.readValue(draftBytes);
            JsonNode canonical = LegacyContractBillingFormat.readCanonical(tree);
            byte[] canonicalBytes = objectMapper.writeValueAsBytes(canonical);
            ContractDraftArtifact draft = draftReader.readValue(canonicalBytes);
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
            throw new ContractDraftArtifactInvalidException(ContractFailureType.DRAFT_SCHEMA_INVALID, exception);
        }
    }

    private void validateResponse(ContractArtifactReference reference, ResponseBytes<GetObjectResponse> responseBytes) {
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

    private void validateDraft(ContractDraftArtifact draft) {
        Set<ConstraintViolation<ContractDraftArtifact>> violations = validator.validate(draft);
        if (!violations.isEmpty()) {
            throw schemaInvalid();
        }
        if (draft.values().hasInvalidContractPeriod()) {
            throw new ContractDraftArtifactInvalidException(ContractFailureType.DRAFT_BUSINESS_INVALID);
        }
    }

    private ContractDraftArtifactInvalidException schemaInvalid() {
        return new ContractDraftArtifactInvalidException(ContractFailureType.DRAFT_SCHEMA_INVALID);
    }

    private ContractStorageUnavailableException unavailable(Throwable cause) {
        Duration retryAfter = s3Properties.getCommitRetryAfter();
        return new ContractStorageUnavailableException(retryAfter, cause);
    }
}

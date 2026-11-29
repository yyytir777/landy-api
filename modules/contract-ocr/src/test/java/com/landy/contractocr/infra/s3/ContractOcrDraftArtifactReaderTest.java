package com.landy.contractocr.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import jakarta.validation.Validation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import tools.jackson.databind.json.JsonMapper;

import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrDraftField;
import com.landy.contractocr.domain.type.ContractOcrFailureType;
import com.landy.contractocr.domain.type.ContractOcrWarningCode;
import com.landy.contractocr.global.exception.ContractDraftArtifactInvalidException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/** S3 draft를 고정 version으로 엄격하게 읽고 schema·업무 규칙·저장소 오류를 사용자 경로와 같이 구분하는지 확인한다. */
class ContractOcrDraftArtifactReaderTest {

    private static final ContractOcrArtifactReference REFERENCE =
            new ContractOcrArtifactReference("draft-key", "draft-v1", "c2hh");

    private final S3Client s3Client = mock(S3Client.class);
    private final ContractOcrDraftArtifactReader reader = new ContractOcrDraftArtifactReader(
            ContractOcrS3Fixtures.clients(s3Client),
            ContractOcrS3Fixtures.properties(),
            ContractOcrS3Fixtures.artifactProperties(),
            Validation.buildDefaultValidatorFactory().getValidator(),
            JsonMapper.builder().build());

    @Test
    @DisplayName("고정 version을 checksum 검증으로 읽고 빠진 키는 누락 값으로 보존한다")
    void readsPinnedVersionWithMissingKeysAsNull() {
        givenObject("""
                {"values":{"name":"홍길동","billingTiming":"POSTPAID","startDate":"2026-01-01"},
                "warnings":[{"field":"rentPrice","code":"MISSING_VALUE","message":"확인 필요"}]}
                """);

        ContractOcrDraftArtifact draft = reader.read(REFERENCE);

        assertThat(draft.values().name()).isEqualTo("홍길동");
        assertThat(draft.values().billingTiming()).isEqualTo(ContractOcrBillingTiming.POSTPAID);
        assertThat(draft.values().rentBillingCycle()).isNull();
        assertThat(draft.values().startDate()).isEqualTo(LocalDate.of(2026, 1, 1));
        assertThat(draft.warnings()).singleElement().satisfies(warning -> {
            assertThat(warning.field()).isEqualTo(ContractOcrDraftField.rentPrice);
            assertThat(warning.code()).isEqualTo(ContractOcrWarningCode.MISSING_VALUE);
        });
        verify(s3Client)
                .getObject(
                        eq(GetObjectRequest.builder()
                                .bucket(ContractOcrS3Fixtures.BUCKET)
                                .key("draft-key")
                                .versionId("draft-v1")
                                .checksumMode(ChecksumMode.ENABLED)
                                .build()),
                        any(ResponseTransformer.class));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"values\":{},\"warnings\":[],\"extra\":1}",
                "{\"values\":{\"unknown\":1},\"warnings\":[]}",
                "{\"values\":{},\"warnings\":[]} {}",
                "{\"values\":{\"name\":\"\"},\"warnings\":[]}",
                "{\"warnings\":[]}",
                "{\"values\":{},\"warnings\":[{\"field\":\"contractType\",\"code\":\"MISSING_VALUE\",\"message\":\"x\"}]}"
            })
    @DisplayName("모르는 키·뒤따르는 토큰·검증 실패·모르는 warning 필드는 schema 오류다")
    void strictSchemaFailures(String json) {
        givenObject(json);

        assertThatThrownBy(() -> reader.read(REFERENCE))
                .isInstanceOfSatisfying(
                        ContractDraftArtifactInvalidException.class,
                        exception -> assertThat(exception.getFailureType())
                                .isEqualTo(ContractOcrFailureType.DRAFT_SCHEMA_INVALID));
    }

    @Test
    @DisplayName("계약 기간이 거꾸로면 업무 규칙 오류다")
    void reversedPeriodIsBusinessInvalid() {
        givenObject("{\"values\":{\"startDate\":\"2026-02-01\",\"endDate\":\"2026-01-01\"},\"warnings\":[]}");

        assertThatThrownBy(() -> reader.read(REFERENCE))
                .isInstanceOfSatisfying(
                        ContractDraftArtifactInvalidException.class,
                        exception -> assertThat(exception.getFailureType())
                                .isEqualTo(ContractOcrFailureType.DRAFT_BUSINESS_INVALID));
    }

    @Test
    @DisplayName("응답 객체의 version·checksum·형식·암호화가 참조와 다르면 schema 오류다")
    void responseMismatchIsSchemaInvalid() {
        byte[] bytes = "{\"values\":{},\"warnings\":[]}".getBytes(StandardCharsets.UTF_8);
        when(s3Client.getObject(any(GetObjectRequest.class), any(ResponseTransformer.class)))
                .thenReturn(ResponseBytes.fromByteArray(
                        response(bytes.length).toBuilder()
                                .serverSideEncryption(ServerSideEncryption.AES256)
                                .build(),
                        bytes));

        assertThatThrownBy(() -> reader.read(REFERENCE)).isInstanceOf(ContractDraftArtifactInvalidException.class);
        assertThatThrownBy(() -> reader.read(new ContractOcrArtifactReference("draft-key", " ", "c2hh")))
                .isInstanceOf(ContractDraftArtifactInvalidException.class);
    }

    @Test
    @DisplayName("S3 4xx는 schema 오류, 5xx·429·client 오류는 재시도할 저장소 장애다")
    void storageErrorsAreClassified() {
        when(s3Client.getObject(any(GetObjectRequest.class), any(ResponseTransformer.class)))
                .thenThrow(s3Exception(404))
                .thenThrow(s3Exception(429))
                .thenThrow(s3Exception(503))
                .thenThrow(SdkClientException.create("down"));

        assertThatThrownBy(() -> reader.read(REFERENCE)).isInstanceOf(ContractDraftArtifactInvalidException.class);
        assertThatThrownBy(() -> reader.read(REFERENCE)).isInstanceOf(ContractStorageUnavailableException.class);
        assertThatThrownBy(() -> reader.read(REFERENCE)).isInstanceOf(ContractStorageUnavailableException.class);
        assertThatThrownBy(() -> reader.read(REFERENCE))
                .isInstanceOf(ContractStorageUnavailableException.class)
                .hasMessage("계약서 저장소를 일시적으로 사용할 수 없습니다.");
    }

    private void givenObject(String json) {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        when(s3Client.getObject(any(GetObjectRequest.class), any(ResponseTransformer.class)))
                .thenReturn(ResponseBytes.fromByteArray(response(bytes.length), bytes));
    }

    private static GetObjectResponse response(long length) {
        return GetObjectResponse.builder()
                .versionId("draft-v1")
                .checksumSHA256("c2hh")
                .contentType("application/json")
                .contentLength(length)
                .serverSideEncryption(ServerSideEncryption.AWS_KMS)
                .ssekmsKeyId(ContractOcrS3Fixtures.KMS_KEY)
                .build();
    }

    private static S3Exception s3Exception(int status) {
        return (S3Exception) S3Exception.builder()
                .statusCode(status)
                .awsErrorDetails(AwsErrorDetails.builder().errorCode("Error").build())
                .build();
    }
}

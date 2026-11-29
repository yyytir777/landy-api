package com.landy.contractocr.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

import jakarta.validation.Validation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumAlgorithm;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import tools.jackson.databind.json.JsonMapper;

import com.landy.contractocr.application.dto.ContractOcrDraftArtifact;
import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.application.dto.ContractOcrPreparedDraftArtifact;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/** 관리자 확정 draft를 사용자 경로와 같은 바이트·checksum·key·객체 속성으로 쓰고 같은 key 충돌을 같은 규칙으로 푸는지 확인한다. */
class ContractOcrDraftArtifactWriterTest {

    private static final String PREFIX = "temporary/users/7/jobs/j/documents/d/";

    private final S3Client s3Client = mock(S3Client.class);
    private final ContractOcrDraftArtifactWriter writer = new ContractOcrDraftArtifactWriter(
            ContractOcrS3Fixtures.clients(s3Client),
            ContractOcrS3Fixtures.properties(),
            ContractOcrS3Fixtures.artifactProperties(),
            new ContractOcrKeyFactory(),
            Validation.buildDefaultValidatorFactory().getValidator(),
            JsonMapper.builder().build());

    @Test
    @DisplayName("직렬화 바이트의 SHA-256을 base64·소문자 hex로 만들고 revision·hex key에 덮어쓰기 없이 KMS·임시 태그로 쓴다")
    void preparesAndWritesTheDraftObject() throws Exception {
        ContractOcrPreparedDraftArtifact prepared = writer.prepare(artifact());
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(prepared.bytes());
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder()
                        .versionId("v1")
                        .checksumSHA256(prepared.checksumSha256())
                        .build());

        ContractOcrArtifactReference written = writer.write(PREFIX, 2, prepared);

        assertThat(new String(prepared.bytes(), StandardCharsets.UTF_8)).startsWith("{\"values\":{\"name\":\"홍길동\"");
        assertThat(prepared.checksumSha256()).isEqualTo(Base64.getEncoder().encodeToString(digest));
        assertThat(prepared.checksumHex()).isEqualTo(HexFormat.of().formatHex(digest));
        String key = PREFIX + "review/revisions/2/" + prepared.checksumHex() + ".json";
        assertThat(written).isEqualTo(new ContractOcrArtifactReference(key, "v1", prepared.checksumSha256()));
        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client).putObject(request.capture(), any(RequestBody.class));
        assertThat(request.getValue())
                .isEqualTo(PutObjectRequest.builder()
                        .bucket(ContractOcrS3Fixtures.BUCKET)
                        .key(key)
                        .contentType("application/json")
                        .contentLength((long) prepared.bytes().length)
                        .checksumAlgorithm(ChecksumAlgorithm.SHA256)
                        .checksumSHA256(prepared.checksumSha256())
                        .serverSideEncryption(ServerSideEncryption.AWS_KMS)
                        .ssekmsKeyId(ContractOcrS3Fixtures.KMS_KEY)
                        .tagging("retention=temporary")
                        .ifNoneMatch("*")
                        .build());
    }

    @Test
    @DisplayName("같은 key가 이미 있으면 같은 내용일 때만 그 객체를 쓰고 다르면 revision 충돌이다")
    void existingObjectIsReusedOnlyWhenIdentical() {
        ContractOcrPreparedDraftArtifact prepared = writer.prepare(artifact());
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(s3Exception(412));
        HeadObjectResponse same = HeadObjectResponse.builder()
                .versionId("existing")
                .checksumSHA256(prepared.checksumSha256())
                .contentType("application/json")
                .contentLength((long) prepared.bytes().length)
                .serverSideEncryption(ServerSideEncryption.AWS_KMS)
                .ssekmsKeyId(ContractOcrS3Fixtures.KMS_KEY)
                .build();
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(same)
                .thenReturn(same.toBuilder().contentLength(1L).build());

        assertThat(writer.write(PREFIX, 1, prepared).versionId()).isEqualTo("existing");
        assertThatThrownBy(() -> writer.write(PREFIX, 1, prepared))
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DRAFT_REVISION_CONFLICT);
    }

    @Test
    @DisplayName("검증 실패·잘못된 경로·S3 4xx는 초안 값 오류, 5xx·429는 재시도할 저장소 장애다")
    void failuresAreClassified() {
        ContractOcrDraftValues reversed = new ContractOcrDraftValues(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                LocalDate.of(2026, 2, 1),
                LocalDate.of(2026, 1, 1));
        assertInvalid(() -> writer.prepare(new ContractOcrDraftArtifact(reversed, List.of())));
        assertInvalid(() -> writer.prepare(null));
        ContractOcrPreparedDraftArtifact prepared = writer.prepare(artifact());
        assertInvalid(() -> writer.write("no-slash", 1, prepared));
        assertInvalid(() -> writer.write(PREFIX, 0, prepared));
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(s3Exception(403))
                .thenThrow(s3Exception(500));
        assertInvalid(() -> writer.write(PREFIX, 1, prepared));
        assertThatThrownBy(() -> writer.write(PREFIX, 1, prepared))
                .isInstanceOf(ContractStorageUnavailableException.class);
    }

    private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DRAFT_INVALID);
    }

    private static ContractOcrDraftArtifact artifact() {
        return new ContractOcrDraftArtifact(
                new ContractOcrDraftValues(
                        "홍길동", "101", "010-1234-5678", 500000L, 0L, 5000000L, 25, null, null, null, null),
                List.of());
    }

    private static S3Exception s3Exception(int status) {
        return (S3Exception) S3Exception.builder()
                .statusCode(status)
                .awsErrorDetails(AwsErrorDetails.builder().errorCode("Error").build())
                .build();
    }
}

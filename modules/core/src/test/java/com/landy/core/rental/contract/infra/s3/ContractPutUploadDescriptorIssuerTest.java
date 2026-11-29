package com.landy.core.rental.contract.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import com.landy.core.fixture.ContractS3PropertiesFixture;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.ContractUploadDescriptor;

class ContractPutUploadDescriptorIssuerTest {

    private static final Instant NOW = Instant.parse("2026-09-30T01:00:00Z");
    private static final String CHECKSUM = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private static final String KMS_KEY = "arn:aws:kms:ap-northeast-2:123456789012:key/contracts";

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ContractS3Properties properties = ContractS3PropertiesFixture.of("contract-bucket", KMS_KEY);

    @Test
    void signsContentEncryptionRetentionAndConditionalWriteConstraintsWithTheSdk() {
        try (S3Presigner presigner = realPresigner()) {
            ContractPutUploadDescriptorIssuer issuer =
                    new ContractPutUploadDescriptorIssuer(presigner, properties, clock);

            ContractUploadDescriptor descriptor =
                    issuer.issue("owned/source", "image/jpeg", 123L, CHECKSUM, NOW.plusSeconds(3600));

            assertThat(descriptor.method()).isEqualTo("PUT");
            assertThat(descriptor.url().getPath()).isEqualTo("/owned/source");
            assertThat(descriptor.headers())
                    .containsEntry("content-length", "123")
                    .containsEntry("content-type", "image/jpeg")
                    .containsEntry("x-amz-checksum-sha256", CHECKSUM)
                    .containsEntry("x-amz-server-side-encryption", "aws:kms")
                    .containsEntry("x-amz-server-side-encryption-aws-kms-key-id", KMS_KEY)
                    .containsEntry("x-amz-tagging", "retention=temporary")
                    .containsEntry("if-none-match", "*")
                    .doesNotContainKey("host");
            assertThatThrownBy(() -> descriptor.headers().put("content-type", "image/png"))
                    .isInstanceOf(UnsupportedOperationException.class);
            String query = URLDecoder.decode(descriptor.url().getRawQuery(), StandardCharsets.UTF_8);
            assertThat(query).contains("X-Amz-Expires=1800");
            assertThat(query).contains("content-length;content-type;host;if-none-match");
            assertThat(query).contains("x-amz-checksum-sha256", "x-amz-tagging");
            // SDK는 실제 서명 시계를 사용한다. 응답의 시각 정책과 서명에 반영한 TTL을 따로 확인한다.
            assertThat(descriptor.expiresAt()).isEqualTo(NOW.plusSeconds(1800));
        }
    }

    // 1500ms 행은 내림을 보호한다. 올림(2초)이면 작업 만료 뒤에도 쓸 수 있는 서명이 된다.
    @ParameterizedTest
    @CsvSource({"90000, 90", "1500, 1"})
    void limitsSignatureToTheRemainingJobLifetimeRoundedDownToWholeSeconds(long remainingMillis, long expectedSeconds) {
        try (S3Presigner presigner = realPresigner()) {
            ContractPutUploadDescriptorIssuer issuer =
                    new ContractPutUploadDescriptorIssuer(presigner, properties, clock);

            ContractUploadDescriptor descriptor =
                    issuer.issue("owned/source", "image/jpeg", 123L, CHECKSUM, NOW.plusMillis(remainingMillis));

            String query = URLDecoder.decode(descriptor.url().getRawQuery(), StandardCharsets.UTF_8);
            assertThat(query).containsPattern("X-Amz-Expires=" + expectedSeconds + "(&|$)");
            assertThat(descriptor.expiresAt()).isEqualTo(NOW.plusSeconds(expectedSeconds));
        }
    }

    @Test
    void rejectsExpiredOrSubsecondJobsBeforeSigning() {
        S3Presigner presigner = mock(S3Presigner.class);
        ContractPutUploadDescriptorIssuer issuer = new ContractPutUploadDescriptorIssuer(presigner, properties, clock);

        for (Instant expiresAt : new Instant[] {NOW.minusSeconds(1), NOW, NOW.plusMillis(999)}) {
            assertThatThrownBy(() -> issuer.issue("owned/source", "image/jpeg", 123L, CHECKSUM, expiresAt))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.CONTRACT_OCR_JOB_NOT_COMMITTABLE);
        }
        verifyNoInteractions(presigner);
    }

    private S3Presigner realPresigner() {
        return S3Presigner.builder()
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(
                        StaticCredentialsProvider.create(AwsBasicCredentials.create("offline-key", "offline-secret")))
                .build();
    }
}

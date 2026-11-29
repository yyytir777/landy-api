package com.landy.admin.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** 원본 열람 URL이 설정한 TTL과 제출 시 고정한 객체 버전으로 서명되는지 실제 SDK 서명기로 확인한다. */
class AdminContractSourceViewUrlIssuerTest {

    private static final String BUCKET = "contract-bucket";

    @Test
    void signsThePinnedVersionWithTheConfiguredTtl() {
        try (S3Presigner presigner = realPresigner()) {
            AdminContractSourceViewUrlIssuer issuer =
                    new AdminContractSourceViewUrlIssuer(presigner, BUCKET, Duration.ofMinutes(10));
            Instant before = Instant.now();

            AdminContractPresignedViewUrl view = issuer.issue("users/7/source", "version-1");

            String query = URLDecoder.decode(URI.create(view.url()).getRawQuery(), StandardCharsets.UTF_8);
            assertThat(view.url()).contains("contract-bucket").contains("/users/7/source");
            assertThat(query).contains("versionId=version-1").containsPattern("X-Amz-Expires=600(&|$)");
            assertThat(view.expiresAt())
                    .isBetween(
                            before.plusSeconds(600).minusSeconds(1),
                            Instant.now().plusSeconds(600));
        }
    }

    @Test
    void omitsBlankVersionIds() {
        try (S3Presigner presigner = realPresigner()) {
            AdminContractSourceViewUrlIssuer issuer =
                    new AdminContractSourceViewUrlIssuer(presigner, BUCKET, Duration.ofMinutes(10));

            AdminContractPresignedViewUrl view = issuer.issue("users/7/source", " ");

            assertThat(view.url()).doesNotContain("versionId");
        }
    }

    @Test
    void rejectsNonPositiveTtl() {
        try (S3Presigner presigner = realPresigner()) {
            assertThatThrownBy(() -> new AdminContractSourceViewUrlIssuer(presigner, BUCKET, Duration.ZERO))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("contract-ocr.s3.view-url-ttl");
            assertThatThrownBy(() -> new AdminContractSourceViewUrlIssuer(presigner, BUCKET, Duration.ofSeconds(-1)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private S3Presigner realPresigner() {
        return S3Presigner.builder()
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(
                        StaticCredentialsProvider.create(AwsBasicCredentials.create("offline-key", "offline-secret")))
                .build();
    }
}

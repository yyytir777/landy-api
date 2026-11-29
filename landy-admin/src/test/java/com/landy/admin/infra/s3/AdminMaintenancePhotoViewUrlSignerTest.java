package com.landy.admin.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import com.landy.admin.application.dto.AdminMaintenancePhotoViewResponse;

/**
 * 집수리 사진 열람 URL이 사용자 경로와 같은 bucket·key·버전·inline 표시·유효 기간으로 서명되고, 만료 시각이 관리자 Clock 기준인지
 * 실제 SDK 서명기로 확인한다. 설정 키와 실제 응답 바이트는 {@code AdminMaintenanceHttpGoldenPostgresTest}가 고정한다.
 */
class AdminMaintenancePhotoViewUrlSignerTest {

    private static final Instant NOW = Instant.parse("2026-09-17T05:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneId.of("Asia/Seoul"));

    // 기본 자격 증명 체인을 쓰는 운영 생성자도 환경과 무관하게 서명하도록 정적 값을 시스템 속성으로 둔다.
    @BeforeEach
    void credentials() {
        System.setProperty("aws.accessKeyId", "signer-test-key");
        System.setProperty("aws.secretAccessKey", "signer-test-secret");
    }

    @AfterEach
    void clearCredentials() {
        System.clearProperty("aws.accessKeyId");
        System.clearProperty("aws.secretAccessKey");
    }

    @Test
    void signsThePinnedVersionInlineWithTheReadTtlAndClockExpiry() {
        AdminMaintenancePhotoViewUrlSigner signer = new AdminMaintenancePhotoViewUrlSigner(
                "maintenance-bucket", "ap-northeast-2", "", Duration.ofMinutes(5), CLOCK);
        try {
            AdminMaintenancePhotoViewResponse view = signer.sign("maintenance/requests/7/a1", "version-1");

            URI url = URI.create(view.url());
            String query = URLDecoder.decode(url.getRawQuery(), StandardCharsets.UTF_8);
            assertThat(url.getHost()).isEqualTo("maintenance-bucket.s3.ap-northeast-2.amazonaws.com");
            assertThat(url.getPath()).isEqualTo("/maintenance/requests/7/a1");
            assertThat(query)
                    .startsWith("response-content-disposition=inline&versionId=version-1&")
                    .containsPattern("X-Amz-Expires=300(&|$)");
            assertThat(view.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
        } finally {
            signer.close();
        }
    }

    @Test
    void unversionedPhotoIsSignedWithoutAVersion() {
        try (S3Presigner presigner = staticPresigner()) {
            AdminMaintenancePhotoViewUrlSigner signer = new AdminMaintenancePhotoViewUrlSigner(
                    presigner, "maintenance-bucket", Duration.ofMinutes(2), CLOCK);

            AdminMaintenancePhotoViewResponse view = signer.sign("maintenance/requests/7/a2", null);

            assertThat(view.url()).doesNotContain("versionId").contains("response-content-disposition=inline");
            assertThat(URLDecoder.decode(URI.create(view.url()).getRawQuery(), StandardCharsets.UTF_8))
                    .containsPattern("X-Amz-Expires=120(&|$)");
            assertThat(view.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(2)));
        }
    }

    @Test
    void customEndpointUsesPathStyleUrls() {
        AdminMaintenancePhotoViewUrlSigner signer = new AdminMaintenancePhotoViewUrlSigner(
                "local-bucket", "ap-northeast-2", "http://localhost:4566", Duration.ofMinutes(5), CLOCK);
        try {
            URI url = URI.create(
                    signer.sign("maintenance/requests/7/a1", "version-1").url());

            assertThat(url.getHost()).isEqualTo("localhost");
            assertThat(url.getPort()).isEqualTo(4566);
            assertThat(url.getPath()).isEqualTo("/local-bucket/maintenance/requests/7/a1");
        } finally {
            signer.close();
        }
    }

    @Test
    void blankBucketCreatesNoSignerAndFailsEachRequest() {
        AdminMaintenancePhotoViewUrlSigner signer =
                new AdminMaintenancePhotoViewUrlSigner("", "ap-northeast-2", "", Duration.ofMinutes(5), CLOCK);

        assertThatThrownBy(() -> signer.sign("maintenance/requests/7/a1", "version-1"))
                .isInstanceOf(IllegalStateException.class);
        signer.close();
    }

    @Test
    void readTtlMustBePositiveAndAtMostFiveMinutes() {
        for (Duration invalid : new Duration[] {null, Duration.ZERO, Duration.ofSeconds(-1), Duration.ofSeconds(301)}) {
            assertThatThrownBy(() -> new AdminMaintenancePhotoViewUrlSigner("", "ap-northeast-2", "", invalid, CLOCK))
                    .as("ttl %s", invalid)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static S3Presigner staticPresigner() {
        return S3Presigner.builder()
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("key", "secret")))
                .build();
    }
}

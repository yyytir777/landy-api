package com.landy.core.maintenance.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;

import com.landy.core.maintenance.application.MaintenancePhotoStorage;

/** 업로드 서명·검증·조회 URL 발급을 확인한다. 정리 배치의 버전 삭제는 landy-batch의 MaintenanceS3PhotoPurgerTest가 확인한다. */
class MaintenanceS3PhotoStorageTest {

    S3Client s3 = mock(S3Client.class);
    S3Presigner signer = mock(S3Presigner.class);
    MaintenanceS3PhotoStorage adapter =
            new MaintenanceS3PhotoStorage(s3, signer, "private-bucket", "", Duration.ofMinutes(5), Clock.systemUTC());

    @Test
    void realPresignerSignsEveryUploadConstraintAndReturnsNoHostHeader() {
        try (S3Presigner realSigner = S3Presigner.builder()
                .region(software.amazon.awssdk.regions.Region.AP_NORTHEAST_2)
                .credentialsProvider(software.amazon.awssdk.auth.credentials.StaticCredentialsProvider.create(
                        software.amazon.awssdk.auth.credentials.AwsBasicCredentials.create(
                                "offline-key", "offline-secret")))
                .build()) {
            MaintenanceS3PhotoStorage realAdapter = new MaintenanceS3PhotoStorage(
                    s3, realSigner, "private-bucket", "alias/photos", Duration.ofMinutes(5), Clock.systemUTC());
            MaintenancePhotoStorage.UploadDescriptor result = realAdapter.issueUpload("owned", "image/png", 9);
            assertThat(result.headers())
                    .containsEntry("if-none-match", "*")
                    .containsEntry("content-type", "image/png")
                    .containsEntry("content-length", "9")
                    .containsEntry("x-amz-server-side-encryption", "aws:kms")
                    .containsEntry("x-amz-server-side-encryption-aws-kms-key-id", "alias/photos")
                    .doesNotContainKey("host");
            String query = java.net.URLDecoder.decode(
                    java.net.URI.create(result.url()).getRawQuery(), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(query).contains("X-Amz-Expires=300");
            assertThat(query).contains("content-length;content-type;host;if-none-match");
        }
    }

    @Test
    void verifiesSizeAndTypeUsingHeadWithoutDownloadingFile() {
        mockObject("v1", "image/png", 9L);
        assertThat(adapter.verify("owned", "image/png", 9).versionId()).isEqualTo("v1");
        ArgumentCaptor<HeadObjectRequest> captor = ArgumentCaptor.forClass(HeadObjectRequest.class);
        verify(s3).headObject(captor.capture());
        assertThat(captor.getValue().bucket()).isEqualTo("private-bucket");
        assertThat(captor.getValue().key()).isEqualTo("owned");
        org.mockito.Mockito.verifyNoMoreInteractions(s3);
    }

    @Test
    void unversionedObjectsDoNotRequireAnEtag() {
        for (String version : new String[] {null, "null"}) {
            org.mockito.Mockito.reset(s3);
            mockObject(version, "image/png", 9L);
            assertThat(adapter.verify("owned", "image/png", 9).versionId()).isNull();
            verify(s3).headObject(any(HeadObjectRequest.class));
            org.mockito.Mockito.verifyNoMoreInteractions(s3);
        }
    }

    @Test
    void rejectsActualTypeAndSizeThatDifferFromUploadIntent() {
        mockObject("v1", "application/pdf", 9L);
        assertThatThrownBy(() -> adapter.verify("owned", "image/png", 9))
                .isInstanceOf(MaintenancePhotoStorage.InvalidPhotoException.class);
        mockObject("v1", "image/png", 10L);
        assertThatThrownBy(() -> adapter.verify("owned", "image/png", 9))
                .isInstanceOf(MaintenancePhotoStorage.InvalidPhotoException.class);
        org.mockito.Mockito.verify(s3, org.mockito.Mockito.never()).getObject(any(GetObjectRequest.class));
    }

    @Test
    void missingObjectIsRetryableAndForbiddenIsStorageFailure() {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(404).build());
        assertThatThrownBy(() -> adapter.verify("owned", "image/png", 9))
                .isInstanceOf(MaintenancePhotoStorage.MissingPhotoException.class);
        org.mockito.Mockito.doThrow(S3Exception.builder().statusCode(403).build())
                .when(s3)
                .headObject(any(HeadObjectRequest.class));
        assertThatThrownBy(() -> adapter.verify("owned", "image/png", 9)).isInstanceOf(S3Exception.class);
    }

    private void mockObject(String version, String type, Long size) {
        when(s3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder()
                        .versionId(version)
                        .contentType(type)
                        .contentLength(size)
                        .build());
    }

    @Test
    void missingBucketAllowsConstructionButRefusesOperations() {
        MaintenanceS3PhotoStorage unconfigured =
                new MaintenanceS3PhotoStorage("", "ap-northeast-2", "", "", Duration.ofMinutes(5), Clock.systemUTC());
        assertThatThrownBy(() -> unconfigured.issueUpload("owned", "image/png", 9))
                .isInstanceOf(IllegalStateException.class);
        unconfigured.close();
    }

    @Test
    void versionIsIncludedInSignedRead() throws Exception {
        PresignedGetObjectRequest signed = mock(PresignedGetObjectRequest.class);
        when(signed.url())
                .thenReturn(
                        java.net.URI.create("https://private.example/pinned").toURL());
        when(signer.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(signed);
        assertThat(adapter.view("owned", "pinned-v1").url()).isEqualTo("https://private.example/pinned");
        ArgumentCaptor<GetObjectPresignRequest> captor = ArgumentCaptor.forClass(GetObjectPresignRequest.class);
        verify(signer).presignGetObject(captor.capture());
        assertThat(captor.getValue().getObjectRequest().versionId()).isEqualTo("pinned-v1");
        assertThat(captor.getValue().signatureDuration()).isEqualTo(Duration.ofMinutes(5));
    }
}

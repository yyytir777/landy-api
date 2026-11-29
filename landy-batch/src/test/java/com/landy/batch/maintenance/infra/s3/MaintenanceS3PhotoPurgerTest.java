package com.landy.batch.maintenance.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteMarkerEntry;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;
import software.amazon.awssdk.services.s3.model.ObjectVersion;

/** 정리 배치의 S3 삭제가 정확한 키의 버전·삭제 마커만 지우고 잘린 조회는 재시도로 남기는지 검증한다. */
class MaintenanceS3PhotoPurgerTest {

    S3Client s3 = mock(S3Client.class);
    MaintenanceS3PhotoPurger purger = new MaintenanceS3PhotoPurger(s3, "private-bucket");

    @Test
    void onlyDeletesExactKeyVersionsAndMarkers() {
        when(s3.listObjectVersions(any(ListObjectVersionsRequest.class)))
                .thenReturn(ListObjectVersionsResponse.builder()
                        .isTruncated(false)
                        .versions(
                                ObjectVersion.builder()
                                        .key("owned")
                                        .versionId("v1")
                                        .build(),
                                ObjectVersion.builder()
                                        .key("owned-other")
                                        .versionId("other")
                                        .build())
                        .deleteMarkers(DeleteMarkerEntry.builder()
                                .key("owned")
                                .versionId("marker")
                                .build())
                        .build());
        purger.purge("owned");
        ArgumentCaptor<ListObjectVersionsRequest> listing = ArgumentCaptor.forClass(ListObjectVersionsRequest.class);
        verify(s3).listObjectVersions(listing.capture());
        assertThat(listing.getValue().bucket()).isEqualTo("private-bucket");
        assertThat(listing.getValue().prefix()).isEqualTo("owned");
        assertThat(listing.getValue().maxKeys()).isEqualTo(100);
        ArgumentCaptor<DeleteObjectRequest> captor = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3, times(2)).deleteObject(captor.capture());
        assertThat(captor.getAllValues()).extracting(DeleteObjectRequest::key).containsOnly("owned");
        assertThat(captor.getAllValues())
                .extracting(DeleteObjectRequest::versionId)
                .containsExactly("v1", "marker");
    }

    @Test
    void truncatedVersionListingLeavesRetryWork() {
        when(s3.listObjectVersions(any(ListObjectVersionsRequest.class)))
                .thenReturn(ListObjectVersionsResponse.builder()
                        .isTruncated(true)
                        .versions(ObjectVersion.builder()
                                .key("owned")
                                .versionId("v1")
                                .build())
                        .build());
        assertThatThrownBy(() -> purger.purge("owned")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingBucketAllowsConstructionButRefusesPurge() {
        MaintenanceS3PhotoPurger unconfigured = new MaintenanceS3PhotoPurger("", "ap-northeast-2", "");
        assertThatThrownBy(() -> unconfigured.purge("owned")).isInstanceOf(IllegalStateException.class);
        unconfigured.close();
    }
}

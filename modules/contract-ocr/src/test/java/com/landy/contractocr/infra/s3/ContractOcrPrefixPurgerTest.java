package com.landy.contractocr.infra.s3;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteMarkerEntry;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.ObjectVersion;
import software.amazon.awssdk.services.s3.model.S3Error;

import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/** 문서 경로 삭제가 사용자 경로와 같이 version·delete marker를 모두 지우고 비워질 때까지 최대 세 번 반복하는지 확인한다. */
class ContractOcrPrefixPurgerTest {

    private static final String PREFIX = "temporary/users/7/jobs/11111111-1111-1111-1111-111111111111/documents/"
            + "22222222-2222-2222-2222-222222222222/";

    private final S3Client s3Client = mock(S3Client.class);
    private final ContractOcrPrefixPurger purger = new ContractOcrPrefixPurger(
            ContractOcrS3Fixtures.clients(s3Client), ContractOcrS3Fixtures.properties(), new ContractOcrKeyFactory());

    @Test
    @DisplayName("version과 delete marker를 조용한 일괄 삭제로 지우고 빈 목록이 나오면 끝낸다")
    void deletesVersionsAndMarkersUntilEmpty() {
        when(s3Client.listObjectVersions(any(ListObjectVersionsRequest.class)))
                .thenReturn(ListObjectVersionsResponse.builder()
                        .versions(ObjectVersion.builder()
                                .key(PREFIX + "a")
                                .versionId("v1")
                                .build())
                        .deleteMarkers(DeleteMarkerEntry.builder()
                                .key(PREFIX + "b")
                                .versionId("m1")
                                .build())
                        .isTruncated(false)
                        .build())
                .thenReturn(
                        ListObjectVersionsResponse.builder().isTruncated(false).build());
        when(s3Client.deleteObjects(any(DeleteObjectsRequest.class)))
                .thenReturn(DeleteObjectsResponse.builder().build());

        purger.purge(PREFIX);

        ArgumentCaptor<DeleteObjectsRequest> request = ArgumentCaptor.forClass(DeleteObjectsRequest.class);
        verify(s3Client).deleteObjects(request.capture());
        org.assertj.core.api.Assertions.assertThat(request.getValue().delete().objects())
                .containsExactly(
                        ObjectIdentifier.builder()
                                .key(PREFIX + "a")
                                .versionId("v1")
                                .build(),
                        ObjectIdentifier.builder()
                                .key(PREFIX + "b")
                                .versionId("m1")
                                .build());
        org.assertj.core.api.Assertions.assertThat(request.getValue().delete().quiet())
                .isTrue();
    }

    @Test
    @DisplayName("세 번 안에 비워지지 않거나 일부 삭제가 실패하면 저장소 장애다")
    void unstableOrPartialDeletionIsUnavailable() {
        when(s3Client.listObjectVersions(any(ListObjectVersionsRequest.class)))
                .thenReturn(ListObjectVersionsResponse.builder()
                        .versions(ObjectVersion.builder()
                                .key(PREFIX + "a")
                                .versionId("v1")
                                .build())
                        .isTruncated(false)
                        .build());
        when(s3Client.deleteObjects(any(DeleteObjectsRequest.class)))
                .thenReturn(DeleteObjectsResponse.builder().build())
                .thenReturn(DeleteObjectsResponse.builder().build())
                .thenReturn(DeleteObjectsResponse.builder().build())
                .thenReturn(DeleteObjectsResponse.builder()
                        .errors(List.of(S3Error.builder().key(PREFIX + "a").build()))
                        .build());

        assertThatThrownBy(() -> purger.purge(PREFIX)).isInstanceOf(ContractStorageUnavailableException.class);
        assertThatThrownBy(() -> purger.purge(PREFIX)).isInstanceOf(ContractStorageUnavailableException.class);
    }

    @Test
    @DisplayName("정해진 문서 경로가 아니면 S3를 부르지 않고 거절한다")
    void rejectsNonDocumentPrefix() {
        assertThatThrownBy(() -> purger.purge("temporary/users/7/")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(s3Client);
    }
}

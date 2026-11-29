package com.landy.contractocr.infra.s3;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.S3Exception;

import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/**
 * 계약서 문서 삭제 시 S3 문서 경로 아래의 모든 version과 delete marker를 제거한다.
 *
 * <p>사용자 경로(core)와 같은 outbox 행을 처리하므로 규칙을 core와 같게 둔다: 정해진 문서 경로만 받고, 한 번에 1,000개씩
 * 목록·삭제하며, 지운 것이 없는 반복이 나올 때까지 최대 3번 반복한다. 3번 안에 비지 않거나 일부 삭제가 실패하면 일시적
 * 저장소 장애다.
 */
@Component
public class ContractOcrPrefixPurger {

    private static final int MAX_KEYS_PER_REQUEST = 1_000;
    private static final int MAX_STABILITY_PASSES = 3;

    private final S3Client s3Client;
    private final ContractOcrS3Properties s3Properties;
    private final ContractOcrKeyFactory keyFactory;

    public ContractOcrPrefixPurger(
            ContractOcrAwsClients awsClients, ContractOcrS3Properties s3Properties, ContractOcrKeyFactory keyFactory) {
        this.s3Client = awsClients.s3();
        this.s3Properties = s3Properties;
        this.keyFactory = keyFactory;
    }

    public void purge(String prefix) {
        if (keyFactory.parseDocumentPrefix(prefix).isEmpty()) {
            throw new IllegalArgumentException("계약서 stored document prefix가 올바르지 않습니다.");
        }
        try {
            for (int pass = 0; pass < MAX_STABILITY_PASSES; pass++) {
                if (purgePass(prefix) == 0) {
                    return;
                }
            }
            throw unavailable(new IllegalStateException("계약서 S3 prefix가 안정적으로 비워지지 않았습니다."));
        } catch (S3Exception | SdkClientException exception) {
            throw unavailable(exception);
        }
    }

    private int purgePass(String prefix) {
        String keyMarker = null;
        String versionIdMarker = null;
        int deletedCount = 0;
        boolean truncated;
        do {
            ListObjectVersionsRequest.Builder request = ListObjectVersionsRequest.builder()
                    .bucket(s3Properties.getBucket())
                    .prefix(prefix)
                    .maxKeys(MAX_KEYS_PER_REQUEST);
            if (keyMarker != null) {
                request.keyMarker(keyMarker);
            }
            if (versionIdMarker != null) {
                request.versionIdMarker(versionIdMarker);
            }
            ListObjectVersionsResponse response = s3Client.listObjectVersions(request.build());
            List<ObjectIdentifier> identifiers = identifiers(prefix, response);
            deleteInBatches(identifiers);
            deletedCount += identifiers.size();
            truncated = Boolean.TRUE.equals(response.isTruncated());
            if (truncated) {
                keyMarker = requireMarker(response.nextKeyMarker(), "nextKeyMarker");
                versionIdMarker = response.nextVersionIdMarker();
            }
        } while (truncated);
        return deletedCount;
    }

    private List<ObjectIdentifier> identifiers(String prefix, ListObjectVersionsResponse response) {
        List<ObjectIdentifier> identifiers = new ArrayList<>();
        response.versions().forEach(version -> identifiers.add(identifier(prefix, version.key(), version.versionId())));
        response.deleteMarkers()
                .forEach(marker -> identifiers.add(identifier(prefix, marker.key(), marker.versionId())));
        return identifiers;
    }

    private ObjectIdentifier identifier(String prefix, String key, String versionId) {
        if (key == null || !key.startsWith(prefix) || versionId == null || versionId.isBlank()) {
            throw new IllegalStateException("계약서 S3 version 응답이 올바르지 않습니다.");
        }
        return ObjectIdentifier.builder().key(key).versionId(versionId).build();
    }

    private void deleteInBatches(List<ObjectIdentifier> identifiers) {
        for (int fromIndex = 0; fromIndex < identifiers.size(); fromIndex += MAX_KEYS_PER_REQUEST) {
            int toIndex = Math.min(fromIndex + MAX_KEYS_PER_REQUEST, identifiers.size());
            DeleteObjectsResponse response = s3Client.deleteObjects(DeleteObjectsRequest.builder()
                    .bucket(s3Properties.getBucket())
                    .delete(Delete.builder()
                            .objects(identifiers.subList(fromIndex, toIndex))
                            .quiet(true)
                            .build())
                    .build());
            if (response.hasErrors()) {
                throw unavailable(new IllegalStateException("계약서 S3 object 일부를 삭제하지 못했습니다."));
            }
        }
    }

    private String requireMarker(String marker, String name) {
        if (marker == null || marker.isBlank()) {
            throw new IllegalStateException("계약서 S3 pagination %s가 없습니다.".formatted(name));
        }
        return marker;
    }

    private ContractStorageUnavailableException unavailable(Throwable cause) {
        Duration retryAfter = s3Properties.getCommitRetryAfter();
        return new ContractStorageUnavailableException(retryAfter, cause);
    }
}

package com.landy.core.rental.contract.infra.s3;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.S3Exception;

import com.landy.core.rental.contract.implementation.ContractDocumentKeyFactory;
import com.landy.usecases.rental.contract.application.ContractStorageUnavailableException;

/**
 * stored document 삭제 시 해당 S3 document prefix 아래의 모든 version을 제거한다.
 */
@Component
@RequiredArgsConstructor
public class ContractStoredDocumentPurger {

    private static final int MAX_KEYS_PER_REQUEST = 1_000;
    private static final int MAX_STABILITY_PASSES = 3;

    private final S3Client s3Client;
    private final ContractS3Properties s3Properties;
    private final ContractDocumentKeyFactory keyFactory;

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

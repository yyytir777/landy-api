package com.landy.batch.maintenance.infra.s3;

import java.net.URI;
import java.time.Duration;

import jakarta.annotation.PreDestroy;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsResponse;

import com.landy.batch.maintenance.application.MaintenancePhotoPurger;

/**
 * 정리 배치 전용 S3 삭제 어댑터다. 업로드 서명·KMS 없이 버전 조회·삭제만 하므로 core 사진 저장소와 같은
 * {@code maintenance.storage.*} 설정으로 자체 클라이언트를 만든다. SDK 클라이언트를 빈으로 노출하지 않아 다른 S3 클라이언트
 * 빈의 주입 대상이 모호해지지 않게 한다.
 */
@Component
public class MaintenanceS3PhotoPurger implements MaintenancePhotoPurger {

    private final S3Client client;
    private final String bucket;
    private DefaultCredentialsProvider credentials;

    @Autowired
    public MaintenanceS3PhotoPurger(
            @Value("${maintenance.storage.bucket:}") String bucket,
            @Value("${maintenance.storage.region:ap-northeast-2}") String region,
            @Value("${maintenance.storage.endpoint:}") String endpoint) {
        this.bucket = bucket;
        if (bucket.isBlank()) {
            client = null;
            return;
        }
        credentials = DefaultCredentialsProvider.builder().build();
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(region))
                .credentialsProvider(credentials)
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(2))
                        .socketTimeout(Duration.ofSeconds(5)))
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(Duration.ofSeconds(20))
                        .apiCallAttemptTimeout(Duration.ofSeconds(8))
                        .build());
        // 로컬 MinIO는 경로 방식 주소만 지원한다.
        if (!endpoint.isBlank()) builder.endpointOverride(URI.create(endpoint)).forcePathStyle(true);
        client = builder.build();
    }

    MaintenanceS3PhotoPurger(S3Client client, String bucket) {
        this.client = client;
        this.bucket = bucket;
    }

    /** 한 번에 최대 100개 버전만 삭제한다. 조회가 잘렸다면 다음 정리 작업에서 이어서 처리하도록 삭제 요청을 보존한다. */
    @Override
    public void purge(String key) {
        requireConfigured();
        ListObjectVersionsResponse versions = client.listObjectVersions(ListObjectVersionsRequest.builder()
                .bucket(bucket)
                .prefix(key)
                .maxKeys(100)
                .build());
        versions.versions().stream().filter(v -> key.equals(v.key())).forEach(v -> deleteVersion(key, v.versionId()));
        versions.deleteMarkers().stream()
                .filter(v -> key.equals(v.key()))
                .forEach(v -> deleteVersion(key, v.versionId()));
        if (Boolean.TRUE.equals(versions.isTruncated()))
            throw new IllegalStateException("Photo purge has more versions to process");
    }

    private void deleteVersion(String key, String version) {
        client.deleteObject(DeleteObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .versionId(version)
                .build());
    }

    private void requireConfigured() {
        if (client == null || bucket.isBlank()) throw new IllegalStateException("Maintenance storage unavailable");
    }

    @PreDestroy
    public void close() {
        if (client != null) client.close();
        if (credentials != null) credentials.close();
    }
}

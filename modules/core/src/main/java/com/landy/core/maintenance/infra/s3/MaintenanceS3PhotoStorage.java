package com.landy.core.maintenance.infra.s3;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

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
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.ServerSideEncryption;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import com.landy.core.maintenance.application.MaintenancePhotoStorage;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoViewResponse;

/** SDK 클라이언트를 직접 관리해 기존 OCR 클라이언트의 빈 주입 대상이 모호해지지 않게 한다. */
@Component
public class MaintenanceS3PhotoStorage implements MaintenancePhotoStorage {

    private final S3Client client;
    private final S3Presigner signer;
    private final String bucket;
    private final String kmsKey;
    private final Duration ttl;
    private final Clock clock;
    private DefaultCredentialsProvider credentials;

    @Autowired
    public MaintenanceS3PhotoStorage(
            @Value("${maintenance.storage.bucket:}") String bucket,
            @Value("${maintenance.storage.region:ap-northeast-2}") String region,
            @Value("${maintenance.storage.kms-key-id:}") String kmsKey,
            @Value("${maintenance.storage.endpoint:}") String endpoint,
            @Value("${maintenance.storage.read-ttl:5m}") Duration ttl,
            Clock clock) {
        this.bucket = bucket;
        this.kmsKey = kmsKey;
        this.ttl = validTtl(ttl);
        this.clock = clock;
        if (bucket.isBlank()) {
            client = null;
            signer = null;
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
        S3Presigner.Builder presigner =
                S3Presigner.builder().region(Region.of(region)).credentialsProvider(credentials);
        if (!endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint)).forcePathStyle(true);
            presigner
                    .endpointOverride(URI.create(endpoint))
                    .serviceConfiguration(S3Configuration.builder()
                            .pathStyleAccessEnabled(true)
                            .build());
        }
        client = builder.build();
        signer = presigner.build();
    }

    MaintenanceS3PhotoStorage(
            S3Client client, S3Presigner signer, String bucket, String kmsKey, Duration ttl, Clock clock) {
        this.client = client;
        this.signer = signer;
        this.bucket = bucket;
        this.kmsKey = kmsKey;
        this.ttl = validTtl(ttl);
        this.clock = clock;
    }

    @Override
    public UploadDescriptor issueUpload(String key, String type, long size) {
        requireConfigured();
        PutObjectRequest.Builder request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(type)
                .contentLength(size)
                .ifNoneMatch("*");
        if (!kmsKey.isBlank())
            request.serverSideEncryption(ServerSideEncryption.AWS_KMS).ssekmsKeyId(kmsKey);
        PresignedPutObjectRequest signed = signer.presignPutObject(PutObjectPresignRequest.builder()
                .putObjectRequest(request.build())
                .signatureDuration(Duration.ofMinutes(5))
                .build());
        Map<String, String> headers = new LinkedHashMap<>();
        signed.signedHeaders().forEach((name, values) -> {
            if (!name.equalsIgnoreCase("host")) headers.put(name.toLowerCase(Locale.ROOT), String.join(",", values));
        });
        return new UploadDescriptor(signed.url().toString(), headers, signed.expiration());
    }

    @Override
    public VerifiedPhoto verify(String key, String type, long size) {
        requireConfigured();
        try {
            HeadObjectResponse head = client.headObject(
                    HeadObjectRequest.builder().bucket(bucket).key(key).build());
            if (head.contentLength() == null || head.contentLength() != size || !type.equals(head.contentType()))
                throw new InvalidPhotoException();
            String version = head.versionId();
            return new VerifiedPhoto("null".equals(version) ? null : version);
        } catch (S3Exception e) {
            if (e.statusCode() == 404) throw new MissingPhotoException();
            throw e;
        }
    }

    @Override
    public MaintenancePhotoViewResponse view(String key, String version) {
        requireConfigured();
        GetObjectRequest.Builder object =
                GetObjectRequest.builder().bucket(bucket).key(key).responseContentDisposition("inline");
        if (version != null) object.versionId(version);
        PresignedGetObjectRequest signed = signer.presignGetObject(GetObjectPresignRequest.builder()
                .getObjectRequest(object.build())
                .signatureDuration(ttl)
                .build());
        return new MaintenancePhotoViewResponse(
                signed.url().toString(), clock.instant().plus(ttl));
    }

    private void requireConfigured() {
        if (client == null || bucket.isBlank()) throw new IllegalStateException("Maintenance storage unavailable");
    }

    private Duration validTtl(Duration value) {
        if (value == null || value.isNegative() || value.isZero() || value.compareTo(Duration.ofMinutes(5)) > 0)
            throw new IllegalArgumentException("Maintenance read TTL must be positive and at most five minutes");
        return value;
    }

    @PreDestroy
    public void close() {
        if (signer != null) signer.close();
        if (client != null) client.close();
        if (credentials != null) credentials.close();
    }
}

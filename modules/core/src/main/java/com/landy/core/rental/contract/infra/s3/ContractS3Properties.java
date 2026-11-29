package com.landy.core.rental.contract.infra.s3;

import java.net.URI;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import lombok.Getter;

/**
 * 계약서 S3 bucket, KMS, endpoint, timeout, upload 정책 설정을 보관한다.
 */
@Getter
@Component
public class ContractS3Properties {

    private final String bucket;
    private final String region;
    private final String kmsKeyId;
    private final URI endpoint;
    private final Duration uploadDescriptorTtl;
    private final String temporaryTag;
    private final String storedTag;
    private final Duration connectionTimeout;
    private final Duration socketTimeout;
    private final Duration apiCallTimeout;
    private final Duration apiCallAttemptTimeout;
    private final Duration commitTimeout;
    private final int headConcurrency;
    private final int maxConcurrentCommits;
    private final Duration commitRetryAfter;

    public ContractS3Properties(
            @Value("${contract-ocr.s3.bucket}") String bucket,
            @Value("${contract-ocr.s3.region}") String region,
            @Value("${contract-ocr.s3.kms-key-id}") String kmsKeyId,
            @Value("${contract-ocr.s3.endpoint:}") String endpoint,
            @Value("${contract-ocr.s3.upload-descriptor-ttl:30m}") Duration uploadDescriptorTtl,
            @Value("${contract-ocr.s3.temporary-tag:retention=temporary}") String temporaryTag,
            @Value("${contract-ocr.s3.stored-tag:retention=stored}") String storedTag,
            @Value("${contract-ocr.s3.connection-timeout:2s}") Duration connectionTimeout,
            @Value("${contract-ocr.s3.socket-timeout:3s}") Duration socketTimeout,
            @Value("${contract-ocr.s3.api-call-timeout:5s}") Duration apiCallTimeout,
            @Value("${contract-ocr.s3.api-call-attempt-timeout:4s}") Duration apiCallAttemptTimeout,
            @Value("${contract-ocr.s3.commit-timeout:30s}") Duration commitTimeout,
            @Value("${contract-ocr.s3.head-concurrency:4}") int headConcurrency,
            @Value("${contract-ocr.s3.max-concurrent-commits:2}") int maxConcurrentCommits,
            @Value("${contract-ocr.s3.commit-retry-after:5s}") Duration commitRetryAfter) {
        Assert.hasText(bucket, "contract-ocr.s3.bucket은 필수입니다.");
        Assert.hasText(region, "contract-ocr.s3.region은 필수입니다.");
        Assert.hasText(kmsKeyId, "contract-ocr.s3.kms-key-id는 필수입니다.");
        Assert.isTrue(
                uploadDescriptorTtl != null && !uploadDescriptorTtl.isZero() && !uploadDescriptorTtl.isNegative(),
                "contract-ocr.s3.upload-descriptor-ttl은 양수여야 합니다.");
        Assert.hasText(temporaryTag, "contract-ocr.s3.temporary-tag는 필수입니다.");
        Assert.hasText(storedTag, "contract-ocr.s3.stored-tag는 필수입니다.");
        assertPositive(connectionTimeout, "contract-ocr.s3.connection-timeout");
        assertPositive(socketTimeout, "contract-ocr.s3.socket-timeout");
        assertPositive(apiCallTimeout, "contract-ocr.s3.api-call-timeout");
        assertPositive(apiCallAttemptTimeout, "contract-ocr.s3.api-call-attempt-timeout");
        assertPositive(commitTimeout, "contract-ocr.s3.commit-timeout");
        Assert.isTrue(headConcurrency > 0, "contract-ocr.s3.head-concurrency는 양수여야 합니다.");
        Assert.isTrue(maxConcurrentCommits > 0, "contract-ocr.s3.max-concurrent-commits는 양수여야 합니다.");
        assertPositive(commitRetryAfter, "contract-ocr.s3.commit-retry-after");
        this.bucket = bucket;
        this.region = region;
        this.kmsKeyId = kmsKeyId;
        this.endpoint = StringUtils.hasText(endpoint) ? URI.create(endpoint) : null;
        this.uploadDescriptorTtl = uploadDescriptorTtl;
        this.temporaryTag = temporaryTag;
        this.storedTag = storedTag;
        this.connectionTimeout = connectionTimeout;
        this.socketTimeout = socketTimeout;
        this.apiCallTimeout = apiCallTimeout;
        this.apiCallAttemptTimeout = apiCallAttemptTimeout;
        this.commitTimeout = commitTimeout;
        this.headConcurrency = headConcurrency;
        this.maxConcurrentCommits = maxConcurrentCommits;
        this.commitRetryAfter = commitRetryAfter;
    }

    public boolean hasEndpoint() {
        return endpoint != null;
    }

    private void assertPositive(Duration value, String propertyName) {
        Assert.isTrue(value != null && !value.isZero() && !value.isNegative(), propertyName + "은 양수여야 합니다.");
    }
}

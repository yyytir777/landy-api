package com.landy.contractocr.infra.s3;

import java.net.URI;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import lombok.Getter;

/**
 * contract-ocr가 쓰는 계약서 S3 bucket·KMS·endpoint·timeout·태그 설정이다.
 *
 * <p>사용자 경로(core)와 같은 버킷의 같은 객체를 다루므로 core와 같은 {@code contract-ocr.s3.*} 키를 같은 기본값으로 읽고,
 * 필수 키(bucket·region·KMS key)가 비면 같은 문구로 기동을 실패시킨다. 업로드 서명처럼 사용자 경로만 쓰는 키는 읽지 않는다.
 * 키의 값은 core 공통 실행 설정이 소유한다.
 */
@Getter
@Component
public class ContractOcrS3Properties {

    private final String bucket;
    private final String region;
    private final String kmsKeyId;
    private final URI endpoint;
    private final String temporaryTag;
    private final String storedTag;
    private final Duration connectionTimeout;
    private final Duration socketTimeout;
    private final Duration apiCallTimeout;
    private final Duration apiCallAttemptTimeout;
    private final Duration commitRetryAfter;

    public ContractOcrS3Properties(
            @Value("${contract-ocr.s3.bucket}") String bucket,
            @Value("${contract-ocr.s3.region}") String region,
            @Value("${contract-ocr.s3.kms-key-id}") String kmsKeyId,
            @Value("${contract-ocr.s3.endpoint:}") String endpoint,
            @Value("${contract-ocr.s3.temporary-tag:retention=temporary}") String temporaryTag,
            @Value("${contract-ocr.s3.stored-tag:retention=stored}") String storedTag,
            @Value("${contract-ocr.s3.connection-timeout:2s}") Duration connectionTimeout,
            @Value("${contract-ocr.s3.socket-timeout:3s}") Duration socketTimeout,
            @Value("${contract-ocr.s3.api-call-timeout:5s}") Duration apiCallTimeout,
            @Value("${contract-ocr.s3.api-call-attempt-timeout:4s}") Duration apiCallAttemptTimeout,
            @Value("${contract-ocr.s3.commit-retry-after:5s}") Duration commitRetryAfter) {
        Assert.hasText(bucket, "contract-ocr.s3.bucket은 필수입니다.");
        Assert.hasText(region, "contract-ocr.s3.region은 필수입니다.");
        Assert.hasText(kmsKeyId, "contract-ocr.s3.kms-key-id는 필수입니다.");
        Assert.hasText(temporaryTag, "contract-ocr.s3.temporary-tag는 필수입니다.");
        Assert.hasText(storedTag, "contract-ocr.s3.stored-tag는 필수입니다.");
        assertPositive(connectionTimeout, "contract-ocr.s3.connection-timeout");
        assertPositive(socketTimeout, "contract-ocr.s3.socket-timeout");
        assertPositive(apiCallTimeout, "contract-ocr.s3.api-call-timeout");
        assertPositive(apiCallAttemptTimeout, "contract-ocr.s3.api-call-attempt-timeout");
        assertPositive(commitRetryAfter, "contract-ocr.s3.commit-retry-after");
        this.bucket = bucket;
        this.region = region;
        this.kmsKeyId = kmsKeyId;
        this.endpoint = StringUtils.hasText(endpoint) ? URI.create(endpoint) : null;
        this.temporaryTag = temporaryTag;
        this.storedTag = storedTag;
        this.connectionTimeout = connectionTimeout;
        this.socketTimeout = socketTimeout;
        this.apiCallTimeout = apiCallTimeout;
        this.apiCallAttemptTimeout = apiCallAttemptTimeout;
        this.commitRetryAfter = commitRetryAfter;
    }

    public boolean hasEndpoint() {
        return endpoint != null;
    }

    private void assertPositive(Duration value, String propertyName) {
        Assert.isTrue(value != null && !value.isZero() && !value.isNegative(), propertyName + "은 양수여야 합니다.");
    }
}

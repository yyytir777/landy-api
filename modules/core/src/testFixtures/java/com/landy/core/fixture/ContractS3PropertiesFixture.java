package com.landy.core.fixture;

import java.time.Duration;

import com.landy.core.rental.contract.infra.s3.ContractS3Properties;

/** 계약서 S3 설정을 운영 기본값(landy-runtime.yml)과 같은 timeout·tag로 만들고 bucket과 KMS key만 테스트마다 바꾼다. */
public final class ContractS3PropertiesFixture {

    private ContractS3PropertiesFixture() {}

    public static ContractS3Properties of(String bucket, String kmsKeyId) {
        return new ContractS3Properties(
                bucket,
                "ap-northeast-2",
                kmsKeyId,
                "",
                Duration.ofMinutes(30),
                "retention=temporary",
                "retention=stored",
                Duration.ofSeconds(2),
                Duration.ofSeconds(3),
                Duration.ofSeconds(5),
                Duration.ofSeconds(4),
                Duration.ofSeconds(30),
                4,
                2,
                Duration.ofSeconds(5));
    }
}

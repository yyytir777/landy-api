package com.landy.contractocr.infra.s3;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import software.amazon.awssdk.services.s3.S3Client;

/** contract-ocr S3 어댑터를 실제 설정 검증과 mock S3 client로 만든다. */
final class ContractOcrS3Fixtures {

    static final String BUCKET = "landy-contract-ocr-test";
    static final String KMS_KEY = "alias/landy-contract-ocr-test";

    private ContractOcrS3Fixtures() {}

    static ContractOcrS3Properties properties() {
        return new ContractOcrS3Properties(
                BUCKET,
                "ap-northeast-2",
                KMS_KEY,
                "",
                "retention=temporary",
                "retention=stored",
                java.time.Duration.ofSeconds(2),
                java.time.Duration.ofSeconds(3),
                java.time.Duration.ofSeconds(5),
                java.time.Duration.ofSeconds(4),
                java.time.Duration.ofSeconds(5));
    }

    static ContractOcrArtifactProperties artifactProperties() {
        return new ContractOcrArtifactProperties(1_048_576, 5_242_880, 20_971_520);
    }

    static ContractOcrAwsClients clients(S3Client s3Client) {
        ContractOcrAwsClients clients = mock(ContractOcrAwsClients.class);
        when(clients.s3()).thenReturn(s3Client);
        return clients;
    }
}

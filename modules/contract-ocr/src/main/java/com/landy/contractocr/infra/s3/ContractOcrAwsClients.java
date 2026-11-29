package com.landy.contractocr.infra.s3;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.retries.DefaultRetryStrategy;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * contract-ocr 전용 AWS 자격증명·S3 client·presigner다.
 *
 * <p>같은 JVM의 사용자 경로(core)가 {@code S3Client}·{@code S3Presigner}·{@code AwsCredentialsProvider}를 타입으로 주입받으므로
 * 그 타입의 빈을 만들지 않고 이 클래스 안에서 직접 만든다. 구성은 core와 같다: 기본 자격증명 체인, URLConnection HTTP client의
 * 연결·응답 timeout, 호출·시도 timeout, SDK 자동 재시도 끔, endpoint가 있으면 path style. 재시도는 호출하는 outbox·관리자가
 * 정한다. 컨텍스트가 닫힐 때 함께 닫는다.
 */
@Component
public class ContractOcrAwsClients implements DisposableBean {

    private final DefaultCredentialsProvider credentialsProvider;
    private final S3Client s3Client;
    private final S3Presigner presigner;

    public ContractOcrAwsClients(ContractOcrS3Properties properties) {
        this.credentialsProvider = DefaultCredentialsProvider.builder().build();
        this.s3Client = s3Client(properties, credentialsProvider);
        this.presigner = presigner(properties, credentialsProvider);
    }

    public AwsCredentialsProvider credentialsProvider() {
        return credentialsProvider;
    }

    public S3Client s3() {
        return s3Client;
    }

    public S3Presigner presigner() {
        return presigner;
    }

    @Override
    public void destroy() {
        presigner.close();
        s3Client.close();
        credentialsProvider.close();
    }

    private static S3Client s3Client(ContractOcrS3Properties properties, AwsCredentialsProvider credentialsProvider) {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(properties.getRegion()))
                .credentialsProvider(credentialsProvider)
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(properties.getConnectionTimeout())
                        .socketTimeout(properties.getSocketTimeout()))
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(properties.getApiCallTimeout())
                        .apiCallAttemptTimeout(properties.getApiCallAttemptTimeout())
                        .retryStrategy(DefaultRetryStrategy.doNotRetry())
                        .build())
                .forcePathStyle(properties.hasEndpoint());
        if (properties.hasEndpoint()) {
            builder.endpointOverride(properties.getEndpoint());
        }
        return builder.build();
    }

    private static S3Presigner presigner(
            ContractOcrS3Properties properties, AwsCredentialsProvider credentialsProvider) {
        S3Presigner.Builder builder = S3Presigner.builder()
                .region(Region.of(properties.getRegion()))
                .credentialsProvider(credentialsProvider);
        if (properties.hasEndpoint()) {
            builder.endpointOverride(properties.getEndpoint())
                    .serviceConfiguration(S3Configuration.builder()
                            .pathStyleAccessEnabled(true)
                            .build());
        }
        return builder.build();
    }
}

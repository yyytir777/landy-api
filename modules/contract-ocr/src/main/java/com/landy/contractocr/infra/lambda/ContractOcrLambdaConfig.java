package com.landy.contractocr.infra.lambda;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.retries.DefaultRetryStrategy;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.LambdaClientBuilder;

import com.landy.contractocr.infra.s3.ContractOcrAwsClients;

/**
 * Contract OCR worker 호출에 사용할 AWS LambdaClient bean을 구성한다. 자격증명은 contract-ocr가 직접 만든 기본 자격증명 체인을
 * 계약서 S3 client와 함께 쓴다.
 */
@Configuration
@ConditionalOnProperty(name = "contract-ocr.analysis.enabled", havingValue = "true")
public class ContractOcrLambdaConfig {

    @Bean
    public LambdaClient contractOcrLambdaClient(
            ContractOcrLambdaProperties properties, ContractOcrAwsClients awsClients) {
        LambdaClientBuilder builder = LambdaClient.builder()
                .region(Region.of(properties.getRegion()))
                .credentialsProvider(awsClients.credentialsProvider())
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(properties.getConnectionTimeout())
                        .socketTimeout(properties.getSocketTimeout()))
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(properties.getApiCallTimeout())
                        .apiCallAttemptTimeout(properties.getApiCallAttemptTimeout())
                        .retryStrategy(DefaultRetryStrategy.doNotRetry())
                        .build());
        if (properties.hasEndpoint()) {
            builder.endpointOverride(properties.getEndpoint());
        }
        return builder.build();
    }
}

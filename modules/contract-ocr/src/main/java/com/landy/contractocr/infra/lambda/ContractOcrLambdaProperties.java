package com.landy.contractocr.infra.lambda;

import java.net.URI;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import lombok.Getter;

/**
 * Lambda region, endpoint, function name, timeout 설정을 보관한다.
 */
@Getter
@Component
@ConditionalOnProperty(name = "contract-ocr.analysis.enabled", havingValue = "true")
public class ContractOcrLambdaProperties {

    private final String region;
    private final URI endpoint;
    private final String analysisFunctionName;
    private final Duration connectionTimeout;
    private final Duration socketTimeout;
    private final Duration apiCallTimeout;
    private final Duration apiCallAttemptTimeout;

    public ContractOcrLambdaProperties(
            @Value("${contract-ocr.lambda.region}") String region,
            @Value("${contract-ocr.lambda.endpoint:}") String endpoint,
            @Value("${contract-ocr.lambda.analysis-function-name}") String analysisFunctionName,
            @Value("${contract-ocr.lambda.connection-timeout:2s}") Duration connectionTimeout,
            @Value("${contract-ocr.lambda.socket-timeout:3s}") Duration socketTimeout,
            @Value("${contract-ocr.lambda.api-call-timeout:5s}") Duration apiCallTimeout,
            @Value("${contract-ocr.lambda.api-call-attempt-timeout:4s}") Duration apiCallAttemptTimeout) {
        Assert.hasText(region, "contract-ocr.lambda.region은 필수입니다.");
        Assert.hasText(analysisFunctionName, "contract-ocr.lambda.analysis-function-name은 필수입니다.");
        assertPositive(connectionTimeout, "contract-ocr.lambda.connection-timeout");
        assertPositive(socketTimeout, "contract-ocr.lambda.socket-timeout");
        assertPositive(apiCallTimeout, "contract-ocr.lambda.api-call-timeout");
        assertPositive(apiCallAttemptTimeout, "contract-ocr.lambda.api-call-attempt-timeout");
        this.region = region;
        this.endpoint = StringUtils.hasText(endpoint) ? URI.create(endpoint) : null;
        this.analysisFunctionName = analysisFunctionName;
        this.connectionTimeout = connectionTimeout;
        this.socketTimeout = socketTimeout;
        this.apiCallTimeout = apiCallTimeout;
        this.apiCallAttemptTimeout = apiCallAttemptTimeout;
    }

    public boolean hasEndpoint() {
        return endpoint != null;
    }

    private void assertPositive(Duration value, String propertyName) {
        Assert.isTrue(value != null && !value.isZero() && !value.isNegative(), propertyName + "은 양수여야 합니다.");
    }
}

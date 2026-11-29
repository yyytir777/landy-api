package com.landy.contractocr.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.convert.ConversionService;

/** 사용자 경로와 같은 contract-ocr.s3.* 키·기본값·기동 검사를 쓰는지 확인한다. */
class ContractOcrS3PropertiesTest {

    // 실행 문맥과 같이 없는 필수 키를 기동 실패로 다루고 "2s" 같은 기간 문자열을 Duration으로 바꾸도록 placeholder 처리와 Boot
    // 변환 서비스를 함께 등록한다.
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class))
            .withBean(
                    ConfigurableApplicationContext.CONVERSION_SERVICE_BEAN_NAME,
                    ConversionService.class,
                    ApplicationConversionService::getSharedInstance)
            .withBean(ContractOcrS3Properties.class);

    @Test
    @DisplayName("bucket·region·KMS key가 비면 기동을 실패시킨다")
    void requiredKeysFailFast() {
        assertThatThrownBy(() -> properties("", "ap-northeast-2", "kms")).hasMessage("contract-ocr.s3.bucket은 필수입니다.");
        assertThatThrownBy(() -> properties("bucket", " ", "kms")).hasMessage("contract-ocr.s3.region은 필수입니다.");
        assertThatThrownBy(() -> properties("bucket", "ap-northeast-2", ""))
                .hasMessage("contract-ocr.s3.kms-key-id는 필수입니다.");
        runner.withPropertyValues("contract-ocr.s3.region=ap-northeast-2", "contract-ocr.s3.kms-key-id=kms")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("endpoint가 있으면 path style 대상 주소로 쓰고 0 이하 timeout은 거절한다")
    void endpointAndTimeouts() {
        ContractOcrS3Properties properties = new ContractOcrS3Properties(
                "bucket",
                "ap-northeast-2",
                "kms",
                "http://localhost:4566",
                "retention=temporary",
                "retention=stored",
                Duration.ofSeconds(2),
                Duration.ofSeconds(3),
                Duration.ofSeconds(5),
                Duration.ofSeconds(4),
                Duration.ofSeconds(5));

        assertThat(properties.getEndpoint()).isEqualTo(URI.create("http://localhost:4566"));
        assertThatThrownBy(() -> new ContractOcrS3Properties(
                        "bucket",
                        "ap-northeast-2",
                        "kms",
                        "",
                        "retention=temporary",
                        "retention=stored",
                        Duration.ZERO,
                        Duration.ofSeconds(3),
                        Duration.ofSeconds(5),
                        Duration.ofSeconds(4),
                        Duration.ofSeconds(5)))
                .hasMessage("contract-ocr.s3.connection-timeout은 양수여야 합니다.");
    }

    private static ContractOcrS3Properties properties(String bucket, String region, String kms) {
        return new ContractOcrS3Properties(
                bucket,
                region,
                kms,
                "",
                "retention=temporary",
                "retention=stored",
                Duration.ofSeconds(2),
                Duration.ofSeconds(3),
                Duration.ofSeconds(5),
                Duration.ofSeconds(4),
                Duration.ofSeconds(5));
    }
}

package com.landy.core.maintenance.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.FileSystemResource;

class MaintenanceStorageConfigTest {

    private static final Path CORE_RESOURCE_DIRECTORY =
            Path.of(System.getProperty("landy.repoRoot"), "modules/core/src/main/resources");

    @ParameterizedTest
    @ValueSource(strings = {"local", "dev", "prod"})
    void reusesExistingOcrSettingsWithoutNewEnvironmentVariables(String profile) throws IOException {
        PropertySourcesPropertyResolver resolver = resolver(
                profile,
                Map.of(
                        "CONTRACT_OCR_S3_BUCKET", "existing-ocr-bucket",
                        "CONTRACT_OCR_S3_KMS_KEY_ID", "alias/existing-ocr",
                        "CONTRACT_OCR_S3_ENDPOINT", "http://localhost:4566"));

        assertThat(resolver.getProperty("maintenance.storage.bucket")).isEqualTo("existing-ocr-bucket");
        assertThat(resolver.getProperty("maintenance.storage.kms-key-id")).isEqualTo("alias/existing-ocr");
        assertThat(resolver.getProperty("maintenance.storage.endpoint")).isEqualTo("http://localhost:4566");
        assertThat(resolver.getProperty("maintenance.storage.region")).isEqualTo("ap-northeast-2");
    }

    @Test
    void explicitMaintenanceSettingsTakePrecedence() throws IOException {
        PropertySourcesPropertyResolver resolver = resolver(
                "prod",
                Map.of(
                        "CONTRACT_OCR_S3_BUCKET", "existing-ocr-bucket",
                        "CONTRACT_OCR_S3_KMS_KEY_ID", "alias/existing-ocr",
                        "CONTRACT_OCR_S3_ENDPOINT", "http://localhost:4566",
                        "MAINTENANCE_STORAGE_BUCKET", "separate-photo-bucket",
                        "MAINTENANCE_STORAGE_REGION", "us-east-1",
                        "MAINTENANCE_STORAGE_KMS_KEY_ID", "alias/photos",
                        "MAINTENANCE_STORAGE_ENDPOINT", "http://localhost:4567"));

        assertThat(resolver.getProperty("maintenance.storage.bucket")).isEqualTo("separate-photo-bucket");
        assertThat(resolver.getProperty("maintenance.storage.region")).isEqualTo("us-east-1");
        assertThat(resolver.getProperty("maintenance.storage.kms-key-id")).isEqualTo("alias/photos");
        assertThat(resolver.getProperty("maintenance.storage.endpoint")).isEqualTo("http://localhost:4567");
    }

    @Test
    void reusesOverriddenOcrRegion() throws IOException {
        PropertySourcesPropertyResolver resolver = resolver("prod", Map.of("contract-ocr.s3.region", "us-west-2"));

        assertThat(resolver.getProperty("maintenance.storage.region")).isEqualTo("us-west-2");
    }

    @Test
    void missingStorageSettingsKeepPhotosUnconfigured() throws IOException {
        PropertySourcesPropertyResolver resolver = resolver("local", Map.of());

        assertThat(resolver.getProperty("maintenance.storage.bucket")).isEmpty();
        assertThat(resolver.getProperty("maintenance.storage.kms-key-id")).isEmpty();
        assertThat(resolver.getProperty("maintenance.storage.endpoint")).isEmpty();
        assertThat(resolver.getProperty("maintenance.storage.region")).isEqualTo("ap-northeast-2");
    }

    @Test
    void explicitEmptyBucketCanDisablePhotosDespiteOcrConfiguration() throws IOException {
        PropertySourcesPropertyResolver resolver = resolver(
                "prod", Map.of("CONTRACT_OCR_S3_BUCKET", "existing-ocr-bucket", "MAINTENANCE_STORAGE_BUCKET", ""));

        assertThat(resolver.getProperty("maintenance.storage.bucket")).isEmpty();
    }

    private PropertySourcesPropertyResolver resolver(String profile, Map<String, Object> environment)
            throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(new MapPropertySource("test-environment", environment));
        // 테스트용 설정 대신 core가 소유한 공통 런타임 설정과 프로파일을 검증한다.
        Path profileConfiguration = CORE_RESOURCE_DIRECTORY.resolve("application-" + profile + ".yml");
        Path runtimeConfiguration = CORE_RESOURCE_DIRECTORY.resolve("landy-runtime.yml");
        loader.load("profile", new FileSystemResource(profileConfiguration)).forEach(sources::addLast);
        loader.load("runtime", new FileSystemResource(runtimeConfiguration)).forEach(sources::addLast);
        return new PropertySourcesPropertyResolver(sources);
    }
}

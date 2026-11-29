package com.landy.apis;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.DefaultResourceLoader;

/**
 * 통합 실행 JAR는 관리자·배치 JAR의 application.yml 대신 각 모듈이 소유한 landy-admin.yml·landy-batch.yml을 import한다.
 * 같은 키는 나중 import(배치)가 이기고 core 프로파일 파일은 모든 import보다 우선하므로, 그 순서가 의도대로인지 확인한다. 관리자 단독
 * 실행과 통합 실행이 관리자가 읽는 설정을 같은 값으로 계산하는지도 확인한다.
 */
class IntegratedConfigurationTest {

    private static final String PROFILE_KEY = "spring.config.activate.on-profile";
    private static final String EXPOSURE_KEY = "management.endpoints.web.exposure.include";

    @Test
    void productionProfileOfTheBundledRuntimeKeepsBatchAndAdminSettings() throws Exception {
        StandardEnvironment environment = environment(applicationConfigFirst("landy-apis/src/main/resources"), "prod");

        assertThat(environment.getProperty("spring.application.name")).isEqualTo("landy");
        assertThat(environment.getProperty(EXPOSURE_KEY))
                .as("배포 게이트가 통합 실행의 batchactivity를 조회한다")
                .isEqualTo("health, prometheus, batchactivity");
        assertThat(environment.getProperty("spring.batch.job.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("spring.flyway.enabled"))
                .as("core prod 설정")
                .isEqualTo("true");
        assertThat(environment.getProperty("contract-ocr.lambda.analysis-function-name"))
                .as("관리자 설정")
                .isEqualTo("landy-contract-ocr-prod");
        assertThat(environment.getProperty("landy.admin.property-geocoding.minimum-request-interval"))
                .as("관리자 지오코딩 설정도 통합 실행에서 로드한다")
                .isEqualTo("500ms");
        assertThat(environment.getProperty("landy.admin.property-geocoding.request-timeout"))
                .isEqualTo("3s");
        // 사용자 API 공통 인증·접근 로그는 관리자 설정이 선언한 관리자 소유 경로를 건너뛴다.
        assertThat(environment.getProperty("landy.web.excluded-path-patterns[0]"))
                .isEqualTo("/v1/admin/**");
        assertThat(environment.getProperty("landy.web.excluded-path-patterns[1]"))
                .isEqualTo("/internal/v1/contract-ocr/**");
        assertThat(environment.getProperty("landy.web.excluded-path-patterns[2]"))
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev", "local"})
    void adminStandaloneAndBundledRuntimeResolveTheSameAdminSettings(String profile) throws Exception {
        StandardEnvironment standalone = environment(applicationConfigFirst("landy-admin/src/main/resources"), profile);
        StandardEnvironment bundled = environment(applicationConfigFirst("landy-apis/src/main/resources"), profile);

        Set<String> adminKeys = configDataKeys(standalone);
        assertThat(adminKeys)
                .as("관리자 단독 실행 설정을 실제로 읽어야 한다")
                .contains(
                        "contract-ocr.callback.max-body-bytes",
                        "jwt.access",
                        "spring.jackson.default-property-inclusion");
        // 실행 이름과, 통합 실행에서만 배치가 더하는 운영 노출 endpoint(batchactivity)는 의도된 차이다.
        Set<String> runtimeIdentity = Set.of("spring.application.name", EXPOSURE_KEY);
        Map<String, String> different = new TreeMap<>();
        for (String key : adminKeys) {
            if (runtimeIdentity.contains(key)) {
                continue;
            }
            String standaloneValue = effectiveValue(standalone, key);
            String bundledValue = effectiveValue(bundled, key);
            if (!java.util.Objects.equals(standaloneValue, bundledValue)) {
                different.put(key, standaloneValue + " (단독) != " + bundledValue + " (통합)");
            }
        }

        assertThat(different)
                .as("관리자가 읽는 설정은 단독 실행과 API 통합 실행에서 같은 값이어야 한다 (profile=%s)", profile)
                .isEmpty();
        assertThat(standalone.getProperty("spring.application.name")).isEqualTo("landy-admin");
        assertThat(bundled.getProperty("spring.application.name")).isEqualTo("landy");
    }

    @Test
    void adminAndBatchKeepTheSameValuesForSharedKeys() throws Exception {
        Map<String, Map<String, Object>> admin = documentsByProfile("landy-admin.yml");
        Map<String, Map<String, Object>> batch = documentsByProfile("landy-batch.yml");

        admin.forEach((profile, adminValues) -> batch.getOrDefault(profile, Map.of())
                .forEach((key, batchValue) -> {
                    if (adminValues.containsKey(key)) {
                        assertThat(adminValues.get(key))
                                .as("통합 실행에서 배치 값이 관리자 값을 덮는다: %s (profile=%s)", key, profile)
                                .isEqualTo(batchValue);
                    }
                }));
    }

    @Test
    void coreConfigurationDoesNotRedefineModuleOwnedKeys() throws Exception {
        Set<String> moduleKeys = new HashSet<>();
        for (String moduleFile : new String[] {"landy-admin.yml", "landy-batch.yml"}) {
            documentsByProfile(moduleFile).values().forEach(values -> moduleKeys.addAll(values.keySet()));
        }
        Set<String> redefined = new HashSet<>();
        for (String coreFile : new String[] {
            "landy-runtime.yml", "application-local.yml", "application-dev.yml", "application-prod.yml"
        }) {
            documentsByProfile(coreFile)
                    .values()
                    .forEach(values -> values.keySet().stream()
                            .filter(moduleKeys::contains)
                            .forEach(key -> redefined.add(coreFile + " " + key)));
        }

        // 공통 노출 목록은 landy-runtime.yml prod 문서가 두고 배치가 자기 endpoint를 더해 덮는다.
        assertThat(redefined)
                .as("모듈 소유 키를 core에 다시 두면 core 프로파일 파일이 모듈 값을 가린다")
                .isSubsetOf("landy-runtime.yml " + EXPOSURE_KEY);
    }

    /** 문서별 키를 profile(기본 문서는 빈 문자열)로 묶는다. */
    private static Map<String, Map<String, Object>> documentsByProfile(String resource) throws Exception {
        Map<String, Map<String, Object>> documents = new HashMap<>();
        for (PropertySource<?> document :
                new YamlPropertySourceLoader().load(resource, new ClassPathResource(resource))) {
            Map<String, Object> values = new HashMap<>();
            for (String name : ((EnumerablePropertySource<?>) document).getPropertyNames()) {
                values.put(name, String.valueOf(document.getProperty(name)));
            }
            Object profile = values.remove(PROFILE_KEY);
            documents
                    .computeIfAbsent(profile == null ? "" : profile.toString(), ignored -> new HashMap<>())
                    .putAll(values);
        }
        return documents;
    }

    /** CI·개발 머신의 환경변수가 결과에 섞이지 않게 설정 파일만으로 실행 환경을 계산한다. */
    private static StandardEnvironment environment(ClassLoader classLoader, String profile) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        ConfigDataEnvironmentPostProcessor.applyTo(environment, new DefaultResourceLoader(classLoader), null, profile);
        return environment;
    }

    /**
     * 우선순위가 가장 높은 설정 값이다. 배포 환경변수로 채우는 필수 값(`${JWT_KEY}` 등)은 테스트 환경에 없으므로 풀 수 있는 placeholder만
     * 풀고 나머지는 식 그대로 비교한다. 두 실행이 같은 환경변수 식을 읽으면 같은 값이 된다.
     */
    private static String effectiveValue(StandardEnvironment environment, String key) {
        for (PropertySource<?> source : environment.getPropertySources()) {
            if (source.containsProperty(key)) {
                return environment.resolvePlaceholders(String.valueOf(source.getProperty(key)));
            }
        }
        return null;
    }

    /** 설정 파일(config data)에서 온 키다. 시스템 속성·환경변수는 두 실행에 같으므로 비교하지 않는다. */
    private static Set<String> configDataKeys(StandardEnvironment environment) {
        Set<String> keys = new TreeSet<>();
        for (PropertySource<?> source : environment.getPropertySources()) {
            if (source.getName().startsWith("Config resource")
                    && source instanceof EnumerablePropertySource<?> enumerable) {
                keys.addAll(Arrays.asList(enumerable.getPropertyNames()));
            }
        }
        keys.remove(PROFILE_KEY);
        keys.removeIf(key -> key.startsWith("spring.config.import"));
        return keys;
    }

    /**
     * 테스트 application.yml 대신 지정한 실행 모듈의 실제 application.yml을 읽고, 나머지 설정은 통합 runtime classpath에서 찾는다.
     * 관리자 실행 모듈의 application.yml을 고르면 관리자 단독 실행과 같은 설정 import 순서를 계산한다.
     */
    private static ClassLoader applicationConfigFirst(String moduleResources) throws MalformedURLException {
        URL mainResources = Path.of(System.getProperty("landy.repoRoot"), moduleResources)
                .toUri()
                .toURL();
        return new URLClassLoader(new URL[] {mainResources}, IntegratedConfigurationTest.class.getClassLoader()) {
            @Override
            public URL getResource(String name) {
                URL own = findResource(name);
                return own != null ? own : super.getResource(name);
            }
        };
    }
}

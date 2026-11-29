package com.landy.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.EntityType;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.AsyncAnnotationBeanPostProcessor;
import org.springframework.util.ClassUtils;

import com.landy.admin.fixture.AdminFirebaseTestConfiguration;

/**
 * 관리자 실행 진입점의 빈 구성을 테스트 설정으로 빠르게 확인한다. 관리자 실행은 관리자·contract-ocr 패키지만 스캔하므로 core·web의 빈과
 * 엔티티가 하나도 만들어지지 않아야 한다(core는 실행 리소스만 제공한다). 운영 classpath만으로 실제 HTTP를 제공하는지는
 * {@link AdminStandaloneRuntimeTest}가 별도 JVM으로 확인한다.
 */
@SpringBootTest(classes = AdminApplication.class)
@Import(AdminFirebaseTestConfiguration.class)
class AdminApplicationBootTest {

    private static final List<String> OWNED_PACKAGES = List.of("com.landy.admin.", "com.landy.contractocr.");

    @Autowired
    private ApplicationContext context;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    void startsWithAdminEntryPointsWithoutApiOrBatchBeans() {
        assertThat(context.containsBean("dispatcherServlet")).isTrue();
        assertThat(context.containsBean("adminBatchController")).isTrue();
        assertThat(context.containsBean("contractOcrAnalysisService")).isTrue();
        assertThat(context.containsBean("contractOcrSlackReviewNotifier")).isTrue();
        assertThat(context.containsBean("contractOcrSlackLegacyOpsNotifier")).isTrue();
        assertThat(context.containsBean("authController")).isFalse();
        assertThat(context.containsBean("batchTriggerScheduler")).isFalse();
    }

    @Test
    void standaloneEntryPointOwnsTheWholeHttpEdge() {
        // 단독 실행 표시는 이 진입점만 읽는다. 관리자 접근 로그가 모든 경로를 맡으므로 공통 접근 로그는 없고,
        // handler 없는 404·405는 관리자 fallback 처리기가 같은 바이트로 변환한다.
        assertThat(context.getEnvironment().getProperty("landy.admin.standalone"))
                .isEqualTo("true");
        assertThat(context.containsBean("adminRequestLoggingFilter")).isTrue();
        assertThat(context.containsBean("requestLoggingFilter")).isFalse();
        assertThat(context.containsBean("adminFallbackExceptionHandler")).isTrue();
        assertThat(context.containsBean("adminAuthenticationInterceptor")).isTrue();
        assertThat(context.containsBean("adminContractOcrCallbackHmacFilter")).isTrue();
    }

    @Test
    void ownsAsyncExecutionWithoutCoreConfiguration() {
        // 관리자 @Async 리스너(FCM 구독 해제·PostHog)는 core AsyncConfig 없이 contract-ocr의 비동기 설정(@EnableAsync, MDC 전달,
        // 종료 대기)으로 실행된다. 이 설정이 빠지면 리스너가 조용히 동기로 바뀐다.
        assertThat(context.getBeansOfType(AsyncAnnotationBeanPostProcessor.class))
                .isNotEmpty();
        assertThat(context.containsBean("contractOcrMdcThreadPoolTaskExecutorCustomizer"))
                .isTrue();
        assertThat(context.containsBean("contractOcrAsyncShutdownLifecycle")).isTrue();
    }

    @Test
    void doesNotCreateCoreOrWebBeans() {
        // 이름으로도 한 번 더 확인한다: 사용자 경로 업무·HTTP 인프라·공용 Clock·JPA auditing 설정이 없다.
        assertThat(Arrays.asList(context.getBeanDefinitionNames()))
                .doesNotContain(
                        "authService",
                        "contractAnalysisDataLifecycle",
                        "contractSideEffectListener",
                        "globalExceptionHandler",
                        "contractOcrExceptionHandler",
                        "webMvcConfig",
                        "authInterceptor",
                        "requestLoggingFilter",
                        "excludedPathPatterns",
                        "clockConfig",
                        "clock",
                        "jpaConfig",
                        "openApiConfig");
        List<String> foreignBeans = Arrays.stream(context.getBeanDefinitionNames())
                .map(name -> name + " -> " + beanTypeName(name))
                .filter(description -> {
                    String type = description.substring(description.indexOf(" -> ") + 4);
                    return type.startsWith("com.landy.")
                            && OWNED_PACKAGES.stream().noneMatch(type::startsWith);
                })
                .toList();

        assertThat(foreignBeans)
                .as("관리자 실행의 Landy 빈은 모두 관리자·contract-ocr 소유여야 한다")
                .isEmpty();
        assertThat(Arrays.stream(context.getBeanDefinitionNames()).map(this::beanTypeName))
                .anyMatch(type -> type.startsWith("com.landy.admin."))
                .anyMatch(type -> type.startsWith("com.landy.contractocr."));
    }

    @Test
    void persistenceUnitOnlyMapsAdminAndContractOcrEntities() {
        List<String> entityTypes = entityManagerFactory.getMetamodel().getEntities().stream()
                .map(EntityType::getJavaType)
                .map(Class::getName)
                .sorted()
                .toList();

        assertThat(entityTypes)
                .as("관리자 실행의 영속성 단위에는 core 엔티티가 없다")
                .isNotEmpty()
                .allMatch(type -> OWNED_PACKAGES.stream().anyMatch(type::startsWith))
                .anyMatch(type -> type.startsWith("com.landy.admin."))
                .anyMatch(type -> type.startsWith("com.landy.contractocr."));
    }

    private String beanTypeName(String beanName) {
        Class<?> type = context.getType(beanName, false);
        return type == null ? "" : ClassUtils.getUserClass(type).getName();
    }

    /**
     * 선택 분석을 켜면 Lambda 호출 빈이 추가로 만들어진다. 이 값은 운영에서 켤 때까지 꺼져 있으므로 켠 상태의 기동 실패가 운영 전환 때
     * 처음 드러나지 않게 여기서 함께 기동한다.
     */
    @Nested
    @SpringBootTest(classes = AdminApplication.class, properties = "contract-ocr.analysis.enabled=true")
    @Import(AdminFirebaseTestConfiguration.class)
    class WithOptionalAnalysisEnabled {

        @Autowired
        private ApplicationContext analysisContext;

        @Test
        void startsWithTheLambdaInvokerUsingOnlyOwnedBeans() {
            assertThat(analysisContext.getEnvironment().getProperty("contract-ocr.analysis.enabled"))
                    .isEqualTo("true");
            assertThat(analysisContext.containsBean("contractOcrAwsAnalysisInvoker"))
                    .isTrue();
            assertThat(Arrays.stream(analysisContext.getBeanDefinitionNames())
                            .map(name -> analysisContext.getType(name, false))
                            .filter(Objects::nonNull)
                            .map(type -> ClassUtils.getUserClass(type).getName()))
                    .anyMatch(type -> type.startsWith("com.landy.contractocr.") && type.contains("Lambda"))
                    .filteredOn(type -> type.startsWith("com.landy."))
                    .allMatch(type -> OWNED_PACKAGES.stream().anyMatch(type::startsWith));
        }
    }
}

package com.landy.apis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.maintenance.application.MaintenanceRequestUseCase;
import com.landy.usecases.notification.application.NotificationUseCase;
import com.landy.web.auth.presentation.AuthInterceptor;

@SpringBootTest
class ApplicationTests {

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    void integratedRuntimeAssemblesApiAdminAndBatchEntryPoints() {
        // admin·batch는 runtimeOnly로 함께 실행된다. 독립 실행은 각 실행 모듈의 *StandaloneRuntimeTest가 별도 JVM으로 확인한다.
        assertThat(applicationContext.containsBean("authController")).isTrue();
        assertThat(applicationContext.containsBean("adminBatchController")).isTrue();
        assertThat(applicationContext.containsBean("batchTriggerScheduler")).isTrue();
    }

    @Test
    void integratedRuntimeSplitsTheHttpEdgeBetweenUserApiAndAdmin() {
        // 관리자 단독 실행 표시와 그때만 쓰는 fallback 처리기는 통합 실행에 없다. 접근 로그는 두 필터가 경로를 나눠 맡는다.
        assertThat(applicationContext.getEnvironment().getProperty("landy.admin.standalone"))
                .isNull();
        assertThat(applicationContext.containsBean("adminFallbackExceptionHandler"))
                .isFalse();
        // 사용자 API의 공용 오류 처리기·문서 설정은 통합 실행에서 하나씩만 있다.
        assertThat(applicationContext.containsBean("globalExceptionHandler")).isTrue();
        assertThat(applicationContext.containsBean("openApiConfig")).isTrue();
        assertThat(applicationContext.containsBean("requestLoggingFilter")).isTrue();
        assertThat(applicationContext.containsBean("adminRequestLoggingFilter")).isTrue();
        assertThat(applicationContext.getEnvironment().getProperty("landy.web.excluded-path-patterns[0]"))
                .isEqualTo("/v1/admin/**");
        assertThat(applicationContext.getEnvironment().getProperty("landy.web.excluded-path-patterns[1]"))
                .isEqualTo("/internal/v1/contract-ocr/**");
    }

    @Test
    void integratedRuntimeExcludesPublicVendorPathsFromAuthentication() throws Exception {
        RequestMappingHandlerMapping mapping =
                applicationContext.getBean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class);
        AuthInterceptor interceptor = applicationContext.getBean(AuthInterceptor.class);

        for (String path : List.of(
                "/v1/maintenance-vendors", "/v1/maintenance-vendors/map", "/v1/maintenance-vendors/map/clusters")) {
            assertThat(mapping.getHandler(new MockHttpServletRequest("GET", path))
                            .getInterceptors())
                    .doesNotContain(interceptor);
        }
        assertThat(mapping.getHandler(new MockHttpServletRequest("GET", "/v1/maintenance-vendors/1"))
                        .getInterceptors())
                .contains(interceptor);
    }

    @Test
    void sharedTypesKeepExactlyOneDefaultCandidateFromTheUserPath() throws Exception {
        // 관리자·contract-ocr는 같은 타입의 빈을 기본 후보에서 빼고 이름으로만 주입받는다. 기본 후보가 둘이면 사용자 경로의 타입 주입이
        // 모호해지고, Boot 자동 구성의 @ConditionalOnMissingBean 판정이 바뀐다.
        ClassLoader classLoader = ApplicationTests.class.getClassLoader();
        for (String typeName : List.of(
                "java.time.Clock",
                "software.amazon.awssdk.services.s3.S3Client",
                "software.amazon.awssdk.services.s3.presigner.S3Presigner",
                "com.google.firebase.FirebaseApp",
                "com.google.firebase.messaging.FirebaseMessaging")) {
            Class<?> type = Class.forName(typeName, false, classLoader);
            assertThat(applicationContext.getBeanProvider(type).getIfUnique())
                    .as("%s의 기본 후보는 하나여야 한다", typeName)
                    .isNotNull();
        }
        assertThat(applicationContext.getBean(java.time.Clock.class)).isSameAs(applicationContext.getBean("clock"));
    }

    @Test
    void publicUseCasesAndInternalConsumersShareTheExistingTransactionalServices() {
        AuthUseCase authentication = applicationContext.getBean(AuthUseCase.class);
        NotificationUseCase notifications = applicationContext.getBean(NotificationUseCase.class);
        MaintenanceRequestUseCase maintenance = applicationContext.getBean(MaintenanceRequestUseCase.class);

        assertThat(authentication).isSameAs(applicationContext.getBean("authService"));
        assertThat(notifications).isSameAs(applicationContext.getBean("notificationService"));
        assertThat(maintenance).isSameAs(applicationContext.getBean("maintenanceRequestService"));
        assertThat(AopUtils.isAopProxy(authentication)).as("인증 쓰기 트랜잭션 프록시 유지").isTrue();
        assertThat(AopUtils.isAopProxy(notifications))
                .as("알림 읽기·쓰기 트랜잭션 프록시 유지")
                .isTrue();
        assertThat(AopUtils.isAopProxy(maintenance))
                .as("집수리 조회 스냅샷·쓰기 트랜잭션 프록시 유지")
                .isTrue();
    }
}

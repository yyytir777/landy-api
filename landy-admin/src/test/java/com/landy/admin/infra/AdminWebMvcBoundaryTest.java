package com.landy.admin.infra;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import com.landy.admin.contractocr.presentation.ContractOcrCallbackGuardInterceptor;
import com.landy.admin.contractocr.presentation.ContractOcrCallbackWebConfig;
import com.landy.admin.domain.type.AdminUserStatus;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.global.auth.AdminAuthenticationInterceptor;
import com.landy.admin.global.auth.AdminJwtCodec;
import com.landy.admin.global.auth.AdminJwtProperties;
import com.landy.admin.global.exception.AdminExceptionHandler;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository.ActiveAccess;
import com.landy.admin.presentation.AdminProbeController;

/**
 * 관리자 MVC 설정만으로 관리자 경로는 관리자 인증을 거치고, 관리자 경로가 아닌 요청(사용자 API의 공개·인증 경로, worker callback이
 * 아닌 handler)은 관리자 인증이 건드리지 않는지 실제 MVC 체인으로 확인한다.
 *
 * <p>관리자 인증은 모든 경로에 등록되므로 관리자 소유가 아닌 요청에 사용자 조회를 하거나 401을 내면 통합 실행의 사용자 API가 깨진다.
 * 사용자 API 공통 인증이 관리자 경로를 건너뛰는지는 통합 실행 테스트(landy-apis {@code IntegratedAdminHttpBoundaryTest})가 확인한다.
 */
class AdminWebMvcBoundaryTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-01T00:00:00Z"), ZoneId.of("Asia/Seoul"));

    private static final AdminJwtCodec JWT_CODEC =
            new AdminJwtCodec(new AdminJwtProperties("asdfarqwfnvlqbviqhfilkasfljwalhbv", 600_000, 30_000_000), CLOCK);

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withUserConfiguration(TestWebConfiguration.class)
            .withBean(ObjectMapper.class, () -> JsonMapper.builder().build())
            .withBean(AdminJwtCodec.class, () -> JWT_CODEC)
            .withBean(AdminUserAccountRepository.class, () -> mock(AdminUserAccountRepository.class));

    @Test
    void adminPathIsAuthenticatedByAdminAuthentication() {
        contextRunner.run(context -> {
            givenAccount(context, UserRole.ADMIN);

            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
            mvc.perform(get("/v1/admin/probe").header(HttpHeaders.AUTHORIZATION, bearer()))
                    .andExpect(status().isOk())
                    .andExpect(content().string("7"));
        });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/app/bootstrap",
                "/v1/auth/login",
                "/v1/auth/phone-verifications",
                "/v1/auth/refresh",
                "/v1/me/probe",
                "/internal/v1/contract-ocr/probe",
                "/v3/api-docs/probe",
                "/scalar/probe",
                "/error"
            })
    void pathsOutsideTheAdminApiAreLeftToTheirOwnModule(String path) {
        contextRunner.run(context -> {
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
            mvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().string("not-admin"));

            verifyNoInteractions(context.getBean(AdminUserAccountRepository.class));
        });
    }

    private static String bearer() {
        return "Bearer " + JWT_CODEC.issue(7L).accessToken();
    }

    private void givenAccount(ApplicationContext context, UserRole role) {
        when(context.getBean(AdminUserAccountRepository.class).findActiveAccess(7L))
                .thenReturn(Optional.of(new ActiveAccess() {
                    @Override
                    public AdminUserStatus getUserStatus() {
                        return AdminUserStatus.VERIFIED;
                    }

                    @Override
                    public UserRole getRole() {
                        return role;
                    }
                }));
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({
        AdminWebMvcConfig.class,
        ContractOcrCallbackWebConfig.class,
        ContractOcrCallbackGuardInterceptor.class,
        AdminAuthenticationInterceptor.class,
        NonAdminProbeController.class,
        AdminProbeController.class,
        AdminExceptionHandler.class
    })
    static class TestWebConfiguration {}

    /** 관리자 소유가 아닌 handler다. 관리자 컨트롤러·worker callback 패키지 밖에 둔다. */
    @RestController
    @TestComponent
    static class NonAdminProbeController {

        @GetMapping({
            "/app/bootstrap",
            "/v1/auth/login",
            "/v1/auth/phone-verifications",
            "/v1/auth/refresh",
            "/v1/me/probe",
            "/internal/v1/contract-ocr/probe",
            "/v3/api-docs/probe",
            "/scalar/probe",
            "/error"
        })
        String notAdmin() {
            return "not-admin";
        }
    }
}

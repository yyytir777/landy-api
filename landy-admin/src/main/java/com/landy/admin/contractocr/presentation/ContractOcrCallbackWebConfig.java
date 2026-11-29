package com.landy.admin.contractocr.presentation;

import java.util.List;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import lombok.RequiredArgsConstructor;

/**
 * Lambda worker의 내부 callback 경로를 공통 HTTP 체인에 연결한다.
 *
 * <p>이 경로는 사용자 토큰 대신 {@link ContractOcrCallbackHmacFilter}의 timestamp·서명으로 인증한다. 통합 실행에서 사용자 API
 * 공통 인증이 이 경로를 건너뛰는 것은 {@code landy-admin.yml}의 {@code landy.web.excluded-path-patterns}가 맡고, 여기서는 API
 * 문서에 서명 헤더를 보안 정의로 표시한다. 경로를 제공하는 landy-admin만 이 설정을 가진다.
 * 서명 검증을 거치지 않은 요청이 callback handler에 닿지 않도록 {@link ContractOcrCallbackGuardInterceptor}를 모든 인터셉터보다
 * 먼저 등록한다.
 */
@Configuration(value = "adminContractOcrCallbackWebConfig", proxyBeanMethods = false)
@RequiredArgsConstructor
public class ContractOcrCallbackWebConfig implements WebMvcConfigurer {

    // worker가 작업을 가져가는 claim 경로만 서명 보안으로 문서화한다. 결과 callback 경로의 문서 표시는 기존과 같다.
    private static final String DOCUMENTED_CALLBACK_PATH_PREFIX = "/internal/v1/contract-ocr/tasks/";
    private static final String TIMESTAMP_SCHEME = "ContractOcrTimestamp";
    private static final String SIGNATURE_SCHEME = "ContractOcrSignature";
    private static final String TIMESTAMP_HEADER = "X-Landy-Timestamp";
    private static final String SIGNATURE_HEADER = "X-Landy-Signature";

    private final ContractOcrCallbackGuardInterceptor contractOcrCallbackGuardInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(contractOcrCallbackGuardInterceptor).order(Ordered.HIGHEST_PRECEDENCE);
    }

    @Bean("adminContractOcrCallbackSecurityCustomizer")
    static OpenApiCustomizer contractOcrCallbackSecurityCustomizer() {
        return openApi -> {
            if (openApi.getComponents() == null) {
                openApi.setComponents(new Components());
            }
            openApi.getComponents()
                    .addSecuritySchemes(TIMESTAMP_SCHEME, callbackHeaderSecurityScheme(TIMESTAMP_HEADER))
                    .addSecuritySchemes(SIGNATURE_SCHEME, callbackHeaderSecurityScheme(SIGNATURE_HEADER));
            if (openApi.getPaths() == null) {
                return;
            }
            openApi.getPaths().forEach((path, pathItem) -> {
                if (!path.startsWith(DOCUMENTED_CALLBACK_PATH_PREFIX)) {
                    return;
                }
                pathItem.readOperations()
                        .forEach(operation -> operation.setSecurity(List.of(new SecurityRequirement()
                                .addList(TIMESTAMP_SCHEME)
                                .addList(SIGNATURE_SCHEME))));
            });
        };
    }

    private static SecurityScheme callbackHeaderSecurityScheme(String headerName) {
        return new SecurityScheme()
                .type(SecurityScheme.Type.APIKEY)
                .in(SecurityScheme.In.HEADER)
                .name(headerName);
    }
}

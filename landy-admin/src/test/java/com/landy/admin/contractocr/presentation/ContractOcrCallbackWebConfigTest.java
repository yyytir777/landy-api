package com.landy.admin.contractocr.presentation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;

/** worker callback의 인증 제외와 문서 보안 정의는 경로를 제공하는 landy-admin이 공통 HTTP 설정에 덧붙인다. */
class ContractOcrCallbackWebConfigTest {

    private static final String CLAIM_PATH = "/internal/v1/contract-ocr/tasks/{attemptId}/claim";
    private static final String FAILURE_PATH = "/internal/v1/contract-ocr/attempts/{attemptId}/failure";

    @Test
    void documentsSignatureHeadersAfterBearerAuthAndAppliesThemToClaimOperations() {
        Operation claim = new Operation();
        Operation failure = new Operation();
        Operation tenants = new Operation();
        OpenAPI openApi = new OpenAPI()
                .components(new Components()
                        .addSecuritySchemes("BearerAuth", new SecurityScheme().type(SecurityScheme.Type.HTTP)))
                .paths(new Paths()
                        .addPathItem(CLAIM_PATH, new PathItem().post(claim))
                        .addPathItem(FAILURE_PATH, new PathItem().post(failure))
                        .addPathItem("/v1/tenants", new PathItem().get(tenants)));

        ContractOcrCallbackWebConfig.contractOcrCallbackSecurityCustomizer().customise(openApi);

        assertThat(openApi.getComponents().getSecuritySchemes().keySet())
                .containsExactly("BearerAuth", "ContractOcrTimestamp", "ContractOcrSignature");
        assertThat(openApi.getComponents().getSecuritySchemes().get("ContractOcrTimestamp"))
                .satisfies(scheme -> {
                    assertThat(scheme.getType()).isEqualTo(SecurityScheme.Type.APIKEY);
                    assertThat(scheme.getIn()).isEqualTo(SecurityScheme.In.HEADER);
                    assertThat(scheme.getName()).isEqualTo("X-Landy-Timestamp");
                });
        assertThat(openApi.getComponents().getSecuritySchemes().get("ContractOcrSignature"))
                .satisfies(scheme -> {
                    assertThat(scheme.getType()).isEqualTo(SecurityScheme.Type.APIKEY);
                    assertThat(scheme.getIn()).isEqualTo(SecurityScheme.In.HEADER);
                    assertThat(scheme.getName()).isEqualTo("X-Landy-Signature");
                });
        assertThat(claim.getSecurity())
                .containsExactly(new SecurityRequirement()
                        .addList("ContractOcrTimestamp")
                        .addList("ContractOcrSignature"));
        // 결과 callback과 사용자 API의 문서 보안 표시는 바꾸지 않는다.
        assertThat(failure.getSecurity()).isNull();
        assertThat(tenants.getSecurity()).isNull();
    }

    @Test
    void addsSchemesEvenWhenNoPathIsDocumented() {
        OpenAPI openApi = new OpenAPI();

        ContractOcrCallbackWebConfig.contractOcrCallbackSecurityCustomizer().customise(openApi);

        assertThat(openApi.getComponents().getSecuritySchemes().keySet())
                .containsExactly("ContractOcrTimestamp", "ContractOcrSignature");
    }
}

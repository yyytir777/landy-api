package com.landy.apis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.jayway.jsonpath.JsonPath;

/**
 * 배포 헬스체크(nginx·docker compose)가 무인증으로 /actuator/health/liveness를 조회할 수 있어야 한다.
 * 인증 인터셉터 구성이 actuator 경로를 막거나 liveness probe 노출이 꺼지면 이 테스트가 깨진다.
 * (deep health인 /actuator/health는 DB 등 외부 의존성을 집계하므로 헬스체크 대상이 아니다.)
 */
@SpringBootTest
class HealthEndpointTest {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void 액추에이터_liveness_헬스체크는_인증_없이_접근할_수_있다() throws Exception {
        mockMvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
    }

    @Test
    void 공용_web_모듈의_OpenAPI_설정이_실행_앱에_연결된다() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.BearerAuth.scheme")
                        .value("bearer"))
                .andExpect(jsonPath("$.components.securitySchemes.ContractOcrTimestamp.type")
                        .value("apiKey"))
                .andExpect(jsonPath("$.components.securitySchemes.ContractOcrSignature.type")
                        .value("apiKey"))
                .andExpect(jsonPath("$.paths['/v1/tenants']").exists());
    }

    @Test
    void 통합_실행의_API_문서는_관리자_API를_빼고_worker_callback만_남긴다() throws Exception {
        // 제외 설정은 관리자 경로를 소유한 landy-admin.yml이 두고, 통합 실행이 그 파일을 import한다.
        String body = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/internal/v1/contract-ocr/tasks/{attemptId}/claim']")
                        .exists())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        List<String> paths = new ArrayList<>(
                JsonPath.<Map<String, Object>>read(body, "$.paths").keySet());

        assertThat(paths)
                .contains("/v1/contract-uploads", "/v1/contract-documents")
                .noneMatch(path -> path.startsWith("/v1/admin") || path.startsWith("/v1/contract-ocr"));
        Map<String, Object> descriptor =
                JsonPath.read(body, "$.components.schemas.ContractUploadDescriptor.properties");
        assertThat(descriptor)
                .containsKeys("method", "url", "expiresAt", "headers")
                .doesNotContainKey("fields");
    }

    @Test
    void tenantWriteSchemasKeepOptionalOverlapApprovalAndImmutableBillingTiming() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        for (String schemaName :
                List.of("CreateTenantRequest", "UpdateTenantRequest", "RegisterContractTenantRequest")) {
            String schemaPath = "$.components.schemas." + schemaName;
            Map<String, Object> schema = JsonPath.read(body, schemaPath);
            Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
            Map<String, Object> approval = (Map<String, Object>) properties.get("allowContractOverlap");
            assertThat(approval).containsEntry("type", "boolean").containsEntry("default", false);
            assertThat((List<String>) schema.getOrDefault("required", List.of()))
                    .doesNotContain("allowContractOverlap");
            if (schemaName.equals("UpdateTenantRequest")) {
                assertThat(properties).doesNotContainKey("billingTiming");
            }
        }
        Path output = Path.of("build", "generated-api", "openapi.json");
        Files.createDirectories(output.getParent());
        Files.writeString(output, body, StandardCharsets.UTF_8);
    }

    @ParameterizedTest
    @CsvSource({
        "/v1/notifications,10",
        "/v1/payments,10",
        "/v1/rooms/{roomId}/memos,10",
        "/v1/sms-histories,10",
        "/v1/tenants/{tenantId}/billings,10",
        "/v1/expenses,20"
    })
    void pagingDocumentationExposesHttpInputsWithoutInternalQueryTypes(String path, int defaultSize) throws Exception {
        String parameters = "$.paths['" + path + "'].get.parameters";
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(parameters + "[?(@.name == 'page')].schema.default")
                        .value(org.hamcrest.Matchers.contains(1)))
                .andExpect(jsonPath(parameters + "[?(@.name == 'page')].schema.type")
                        .value(org.hamcrest.Matchers.contains("integer")))
                .andExpect(jsonPath(parameters + "[?(@.name == 'size')].schema.type")
                        .value(org.hamcrest.Matchers.contains("integer")))
                .andExpect(jsonPath(parameters + "[?(@.name == 'size')].schema.default")
                        .value(org.hamcrest.Matchers.contains(defaultSize)))
                .andExpect(jsonPath(parameters + "[?(@.name == 'page')].required")
                        .value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath(parameters + "[?(@.name == 'size')].required")
                        .value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath(
                                parameters
                                        + "[?(@.name == 'pageable' || @.name == 'pagination' || @.name == 'pageIndex' || @.name == 'sort')]")
                        .isEmpty())
                .andExpect(jsonPath("$.components.schemas.PaginationRequest").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.PageQuery").doesNotExist());
    }

    @Test
    void rentalTrendDocumentsSupportedLengthsAndDefault() throws Exception {
        String parameters = "$.paths['/v1/rental/summary'].get.parameters";
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(parameters + "[?(@.name == 'trendMonths')].schema.type")
                        .value(org.hamcrest.Matchers.contains("integer")))
                .andExpect(jsonPath(parameters + "[?(@.name == 'trendMonths')].schema.default")
                        .value(org.hamcrest.Matchers.contains(6)))
                .andExpect(jsonPath(parameters + "[?(@.name == 'trendMonths')].schema.enum[0]")
                        .value(org.hamcrest.Matchers.contains(6)))
                .andExpect(jsonPath(parameters + "[?(@.name == 'trendMonths')].schema.enum[1]")
                        .value(org.hamcrest.Matchers.contains(12)))
                .andExpect(jsonPath(parameters + "[?(@.name == 'trendMonths')].schema.enum[2]")
                        .value(org.hamcrest.Matchers.contains(24)))
                .andExpect(jsonPath(parameters + "[?(@.name == 'trendMonths')].required")
                        .value(org.hamcrest.Matchers.contains(false)));
    }

    @ParameterizedTest
    @CsvSource({"/v1/rental-contracts/{tenantId}/billings", "/v1/tenants/{tenantId}/billings"})
    void billingHistoryDocumentsOptionalNextMonth(String path) throws Exception {
        String parameters = "$.paths['" + path + "'].get.parameters";
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(parameters + "[?(@.name == 'includeNextMonth')].schema.type")
                        .value(org.hamcrest.Matchers.contains("boolean")))
                .andExpect(jsonPath(parameters + "[?(@.name == 'includeNextMonth')].schema.default")
                        .value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath(parameters + "[?(@.name == 'includeNextMonth')].required")
                        .value(org.hamcrest.Matchers.contains(false)));
    }

    @Test
    void calendarDocumentsScheduleMonthAndResponse() throws Exception {
        String operation = "$.paths['/v1/rental/calendar'].get";
        String body = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".parameters[?(@.name == 'month')].required")
                        .value(org.hamcrest.Matchers.contains(true)))
                .andExpect(jsonPath(operation + ".parameters[?(@.name == 'month')].schema.format")
                        .value(org.hamcrest.Matchers.contains("year-month")))
                .andExpect(jsonPath(operation + ".parameters[?(@.name == 'propertyId')].required")
                        .value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath(operation + ".responses['200'].content['*/*'].schema['$ref']")
                        .value("#/components/schemas/RentalCalendarResponse"))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        String eventRef =
                JsonPath.read(body, "$.components.schemas.RentalCalendarResponse.properties.items.items['$ref']");
        String eventSchema = eventRef.substring(eventRef.lastIndexOf('/') + 1);
        List<String> eventTypes =
                JsonPath.read(body, "$.components.schemas." + eventSchema + ".properties.eventType.enum");
        assertThat(eventTypes).containsExactly("PAYMENT_DUE", "CONTRACT_END");
    }

    @Test
    void paymentCreationDocumentsActualCreatedResponse() throws Exception {
        String responses = "$.paths['/v1/payments'].post.responses";
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(responses + "['201'].content['application/json'].schema['$ref']")
                        .value("#/components/schemas/PaymentResponse"))
                .andExpect(jsonPath(responses + "['200']").doesNotExist());
    }
}

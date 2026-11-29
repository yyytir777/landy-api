package com.landy.web.global.config;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.Set;

import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;

import com.landy.web.global.presentation.paging.Pagination;

@Configuration
public class OpenApiConfig {

    private static final String YEAR_MONTH_DESCRIPTION = "yyyy-MM";
    private static final String YEAR_MONTH_FORMAT = "year-month";
    private static final String YEAR_MONTH_EXAMPLE = "2026-06";
    private static final String PAGE_PARAMETER_NAME = "page";
    private static final String SORT_PARAMETER_NAME = "sort";
    private static final String QUERY_PARAMETER_LOCATION = "query";
    private static final String PAGE_PARAMETER_DESCRIPTION =
            "One-based page index (1..N). If omitted, the first page is used.";
    private static final BigDecimal PAGE_PARAMETER_MINIMUM = BigDecimal.ONE;

    static {
        SpringDocUtils.getConfig().replaceWithSchema(YearMonth.class, yearMonthSchema());
    }

    /** 사용자 토큰 인증을 기본 보안으로 둔다. 자체 인증하는 경로의 보안 정의는 그 경로를 제공하는 실행 모듈이 덧붙인다. */
    @Bean
    public OpenAPI openAPI() {
        return new OpenAPI()
                .components(new Components()
                        .addSecuritySchemes(
                                "BearerAuth",
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("BearerAuth"));
    }

    @Bean
    OperationCustomizer pageableParameterOperationCustomizer() {
        return (operation, handlerMethod) -> {
            Arrays.stream(handlerMethod.getMethodParameters())
                    .map(parameter -> parameter.getParameterAnnotation(Pagination.class))
                    .filter(java.util.Objects::nonNull)
                    .forEach(pagination -> {
                        operation.addParametersItem(new Parameter()
                                .name(PAGE_PARAMETER_NAME)
                                .in(QUERY_PARAMETER_LOCATION)
                                .required(false)
                                .description(PAGE_PARAMETER_DESCRIPTION)
                                .schema(new Schema<Integer>()
                                        .types(Set.of("integer"))
                                        .minimum(BigDecimal.ONE)
                                        ._default(1)));
                        operation.addParametersItem(new Parameter()
                                .name("size")
                                .in(QUERY_PARAMETER_LOCATION)
                                .required(false)
                                .description("The size of the page to be returned")
                                .schema(new Schema<Integer>()
                                        .types(Set.of("integer"))
                                        .minimum(BigDecimal.ONE)
                                        ._default(pagination.defaultSize())));
                    });
            if (operation.getParameters() == null) {
                return operation;
            }

            operation.getParameters().removeIf(OpenApiConfig::isSortQueryParameter);
            operation.getParameters().stream()
                    .filter(OpenApiConfig::isPageQueryParameter)
                    .forEach(OpenApiConfig::applyPageParameterSchema);

            return operation;
        };
    }

    private static StringSchema yearMonthSchema() {
        StringSchema schema = new StringSchema();
        schema.setFormat(YEAR_MONTH_FORMAT);
        schema.setExample(YEAR_MONTH_EXAMPLE);
        schema.setDescription(YEAR_MONTH_DESCRIPTION);
        return schema;
    }

    private static boolean isPageQueryParameter(Parameter parameter) {
        return PAGE_PARAMETER_NAME.equals(parameter.getName()) && QUERY_PARAMETER_LOCATION.equals(parameter.getIn());
    }

    private static boolean isSortQueryParameter(Parameter parameter) {
        return SORT_PARAMETER_NAME.equals(parameter.getName()) && QUERY_PARAMETER_LOCATION.equals(parameter.getIn());
    }

    private static void applyPageParameterSchema(Parameter parameter) {
        parameter.setDescription(PAGE_PARAMETER_DESCRIPTION);
        if (parameter.getSchema() != null) {
            parameter.getSchema().setMinimum(PAGE_PARAMETER_MINIMUM);
        }
    }
}

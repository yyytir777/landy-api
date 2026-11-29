package com.landy.apis.rental.presentation;

import java.util.List;

import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.media.IntegerSchema;

@Configuration(proxyBeanMethods = false)
public class RentalOpenApiConfig {

    @Bean
    public OperationCustomizer rentalTrendMonthsCustomizer() {
        return (operation, handlerMethod) -> {
            if (handlerMethod.getBeanType() == RentalController.class
                    && handlerMethod.getMethod().getName().equals("getSummary")
                    && operation.getParameters() != null) {
                operation.getParameters().stream()
                        .filter(parameter -> "trendMonths".equals(parameter.getName()))
                        .forEach(parameter -> {
                            // Swagger의 allowableValues는 문자열로 저장되므로 공개 계약의 숫자 enum으로 보정한다.
                            IntegerSchema schema = new IntegerSchema();
                            schema.setEnum(List.of(6, 12, 24));
                            schema.setDefault(6);
                            parameter.setSchema(schema);
                        });
            }
            return operation;
        };
    }
}

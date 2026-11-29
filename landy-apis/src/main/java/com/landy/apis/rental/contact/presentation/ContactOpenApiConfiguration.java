package com.landy.apis.rental.contact.presentation;

import java.util.List;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Discriminator;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;

import com.landy.usecases.rental.contact.application.dto.ContactDirectoryResponse;
import com.landy.usecases.rental.contact.application.dto.ContactItem;
import com.landy.usecases.rental.contact.application.dto.ManagementContactItem;
import com.landy.usecases.rental.contact.application.dto.TenantContactItem;

/** HTTP 스키마에 연락처 종류별 상수와 식별자를 명시해 oneOf를 모호하지 않게 한다. */
@Configuration(proxyBeanMethods = false)
public class ContactOpenApiConfiguration {

    @Bean
    public OpenApiCustomizer contactDirectoryOpenApiCustomizer() {
        return this::describeContactItems;
    }

    private void describeContactItems(OpenAPI openApi) {
        if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) return;
        describeVariant(openApi, TenantContactItem.class.getSimpleName(), "TENANT", "tenantId");
        describeVariant(openApi, ManagementContactItem.class.getSimpleName(), "MANAGEMENT", "managementContactId");
        Discriminator discriminator = new Discriminator()
                .propertyName("type")
                .mapping("TENANT", "#/components/schemas/" + TenantContactItem.class.getSimpleName())
                .mapping("MANAGEMENT", "#/components/schemas/" + ManagementContactItem.class.getSimpleName());
        Schema<?> item = openApi.getComponents().getSchemas().get(ContactItem.class.getSimpleName());
        if (item != null) item.setDiscriminator(discriminator);
        Schema<?> directory = openApi.getComponents().getSchemas().get(ContactDirectoryResponse.class.getSimpleName());
        if (directory != null && directory.getProperties() != null) {
            Schema<?> items = directory.getProperties().get("items");
            if (items != null && items.getItems() != null) items.getItems().setDiscriminator(discriminator);
        }
    }

    private void describeVariant(OpenAPI openApi, String schemaName, String type, String idField) {
        Schema<?> schema = openApi.getComponents().getSchemas().get(schemaName);
        if (schema == null) return;
        StringSchema typeSchema = new StringSchema();
        typeSchema.setEnum(List.of(type));
        schema.addProperty("type", typeSchema);
        schema.addRequiredItem("type");
        schema.addRequiredItem(idField);
    }
}

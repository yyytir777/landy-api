package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.core.converter.ResolvedSchema;
import io.swagger.v3.oas.models.media.Schema;

import com.landy.admin.presentation.dto.AdminContractDraftValuesRequest;
import com.landy.admin.presentation.dto.AdminContractDraftValuesResponse;
import com.landy.admin.presentation.dto.AdminRegisterContractDocumentRequest;
import com.landy.admin.presentation.dto.AdminTenantDetailHttpResponse;
import com.landy.admin.presentation.dto.AdminTenantSummaryHttpResponse;
import com.landy.admin.presentation.dto.AdminUserTenantSummaryHttpResponse;

/**
 * 관리자 HTTP는 정규 청구 빈도만 노출하고 저장 artifact와 worker의 다른 계약은 유지한다.
 */
class AdminContractOcrSchemaNameTest {

    @Test
    void everyAdminHttpSchemaExposesOnlyCanonicalRentChargeFrequency() {
        for (Class<?> dto : List.of(
                AdminTenantDetailHttpResponse.class,
                AdminTenantSummaryHttpResponse.class,
                AdminUserTenantSummaryHttpResponse.class,
                AdminContractDraftValuesRequest.class,
                AdminContractDraftValuesResponse.class,
                AdminRegisterContractDocumentRequest.class)) {
            ResolvedSchema resolved =
                    new ModelConverters(true).resolveAsResolvedSchema(new AnnotatedType(dto).resolveAsRef(true));
            String schemaName = resolved.schema.get$ref().substring("#/components/schemas/".length());
            Schema<?> schema = resolved.referencedSchemas.get(schemaName);
            assertThat(schema.getProperties()).doesNotContainKey("rentBillingCycle");
            Schema<?> frequency = schema.getProperties().get("rentChargeFrequency");
            assertThat(frequency).as("%s frequency", dto.getSimpleName()).isNotNull();
            assertThat(frequency.getEnum()).extracting(Object::toString).containsExactly("MONTHLY", "ONE_TIME");
            assertThat(frequency.getDeprecated()).isNotEqualTo(Boolean.TRUE);
        }
    }
}

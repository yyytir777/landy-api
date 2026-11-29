package com.landy.core.rental.contract.implementation.pdf;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import com.landy.core.rental.property.implementation.PropertyReader;
import com.landy.core.rental.tenant.implementation.TenantReader;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.tenant.application.dto.TenantResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

class ContractPdfRequestReaderTest {
    private final TenantReader tenants = mock(TenantReader.class);
    private final PropertyReader properties = mock(PropertyReader.class);
    private final ContractLandlordReader users = mock(ContractLandlordReader.class);
    private final ContractPdfRequestReader reader = new ContractPdfRequestReader(tenants, properties, users);

    @Test
    void stopsBeforeOtherDataWhenTenantIsForbidden() {
        when(tenants.getTenant(1L, 31L)).thenThrow(BusinessException.of(ErrorCode.TENANT_FORBIDDEN));
        assertThatThrownBy(() -> reader.read(1L, 31L)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(properties, users);
    }

    @Test
    void rejectsUnsupportedContracts() {
        for (ExternalContractType type : ExternalContractType.values()) {
            for (ExternalBillingCycle cycle : ExternalBillingCycle.values()) {
                if (type == ExternalContractType.ROOM && cycle == ExternalBillingCycle.MONTHLY) continue;
                var tenant = mock(TenantResponse.class);
                when(tenants.getTenant(1L, 31L)).thenReturn(tenant);
                when(tenant.contractType()).thenReturn(type);
                when(tenant.rentBillingCycle()).thenReturn(cycle);
                assertThatThrownBy(() -> reader.read(1L, 31L)).isInstanceOf(BusinessException.class);
            }
        }
        verifyNoInteractions(properties, users);
    }
}

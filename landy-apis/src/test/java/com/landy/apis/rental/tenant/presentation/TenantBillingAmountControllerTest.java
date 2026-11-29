package com.landy.apis.rental.tenant.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.application.dto.RentalInputConstraints;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

@ExtendWith(MockitoExtension.class)
class TenantBillingAmountControllerTest {

    @Mock
    private AuthUseCase authUseCase;

    @Mock
    private TenantUseCase tenantUseCase;

    @Mock
    private TenantBillingQueryUseCase tenantBillingQueryUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        mockMvc = MockMvcBuilders.standaloneSetup(new TenantController(tenantUseCase, tenantBillingQueryUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver(), new PaginationArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void inRangeFieldsWithOverflowingTotalReachApplicationAs422() throws Exception {
        // 포함 상한의 개별 필드는 HTTP 검증을 통과하고, 합계 초과는 400이 아닌 업무 422다(docs/DOMAIN.md).
        when(tenantUseCase.createTenant(eq(1L), any()))
                .thenThrow(BusinessException.of(ErrorCode.TENANT_BILLING_AMOUNT_INVALID));
        create("2026-10-01", "MONTHLY", RentalInputConstraints.MAX_AMOUNT, 1L)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("/problems/tenant-billing-amount-invalid"));
        verify(tenantUseCase).createTenant(eq(1L), any());
    }

    @ParameterizedTest
    @ValueSource(longs = {100000000001L, 4611686018427387904L})
    void rejectsOversizedFieldBeforeApplication(long rent) throws Exception {
        create("2026-10-01", "MONTHLY", rent, 0L)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));
        verifyNoInteractions(tenantUseCase);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MONTHLY", "YEARLY"})
    void totalExactlyAtLimitPreservesAmountsInCommand(String cycle) throws Exception {
        when(tenantUseCase.createTenant(eq(1L), any())).thenReturn(31L);
        create("2026-08-01", cycle, RentalInputConstraints.MAX_AMOUNT - 1, 1L)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(31));
        ArgumentCaptor<CreateTenantCommand> command = ArgumentCaptor.forClass(CreateTenantCommand.class);
        verify(tenantUseCase).createTenant(eq(1L), command.capture());
        assertThat(command.getValue().rentPrice()).isEqualTo(RentalInputConstraints.MAX_AMOUNT - 1);
        assertThat(command.getValue().maintenanceFee()).isEqualTo(1L);
        assertThat(command.getValue().rentBillingCycle())
                .isEqualTo("YEARLY".equals(cycle) ? ExternalBillingCycle.ONE_TIME : ExternalBillingCycle.MONTHLY);
    }

    @Test
    void partialUpdateMapsOnlyGivenFieldsAndRejectsOversizedInput() throws Exception {
        mockMvc.perform(patch("/v1/tenants/31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"maintenanceFee\":2}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/v1/tenants/31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"maintenanceFee\":100000000001}"))
                .andExpect(status().isBadRequest());
        ArgumentCaptor<UpdateTenantCommand> command = ArgumentCaptor.forClass(UpdateTenantCommand.class);
        verify(tenantUseCase).updateTenant(eq(1L), eq(31L), command.capture());
        assertThat(command.getValue().maintenanceFee()).isEqualTo(2L);
        assertThat(command.getValue().rentPrice()).isNull();
    }

    private org.springframework.test.web.servlet.ResultActions create(
            String start, String cycle, long rent, long maintenance) throws Exception {
        String body =
                "{\"name\":\"계약\",\"roomNumber\":\"101\",\"phone\":\"010-1234-5678\",\"rentPrice\":%d,\"maintenanceFee\":%d,\"depositAmount\":0,\"paymentDay\":5,\"startDate\":\"%s\",\"rentBillingCycle\":\"%s\",\"propertyId\":11}"
                        .formatted(rent, maintenance, start, cycle);
        return mockMvc.perform(post("/v1/tenants")
                .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}

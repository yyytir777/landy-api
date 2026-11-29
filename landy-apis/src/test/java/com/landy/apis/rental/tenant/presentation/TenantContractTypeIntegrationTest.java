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

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

import tools.jackson.databind.json.JsonMapper;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

@ExtendWith(MockitoExtension.class)
class TenantContractTypeIntegrationTest {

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

    @ParameterizedTest
    @ValueSource(strings = {"ROOM", "COMMERCIAL", "OTHERS", "PARKING"})
    void creationPreservesEveryPublicContractTypeAndParkingInput(String type) throws Exception {
        when(tenantUseCase.createTenant(eq(1L), any())).thenReturn(31L);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("contractType", type);
        if (!type.equals("PARKING")) fields.put("roomNumber", "101");
        else fields.put("vehicleNumber", "12가3456");
        postTenant(fields)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(31));
        ArgumentCaptor<CreateTenantCommand> command = ArgumentCaptor.forClass(CreateTenantCommand.class);
        verify(tenantUseCase).createTenant(eq(1L), command.capture());
        assertThat(command.getValue().contractType()).isEqualTo(ExternalContractType.valueOf(type));
        assertThat(command.getValue().roomNumber()).isEqualTo(type.equals("PARKING") ? null : "101");
        assertThat(command.getValue().vehicleNumber()).isEqualTo(type.equals("PARKING") ? "12가3456" : null);
    }

    @Test
    void creationPassesExplicitNonDefaultBillingPolicyToCommand() throws Exception {
        when(tenantUseCase.createTenant(eq(1L), any())).thenReturn(31L);
        // PREPAID는 생략 시 기본값이므로 명시 매핑을 증명하려면 POSTPAID를 보낸다. YEARLY+POSTPAID는 업무 규칙상 거절된다.
        postTenant(Map.of(
                        "roomNumber",
                        "101",
                        "rentPrice",
                        500000,
                        "maintenanceFee",
                        50000,
                        "rentBillingCycle",
                        "MONTHLY",
                        "billingTiming",
                        "POSTPAID"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(31));
        ArgumentCaptor<CreateTenantCommand> command = ArgumentCaptor.forClass(CreateTenantCommand.class);
        verify(tenantUseCase).createTenant(eq(1L), command.capture());
        assertThat(command.getValue().billingTiming()).isEqualTo(ExternalBillingTiming.POSTPAID);
        assertThat(command.getValue().rentBillingCycle()).isEqualTo(ExternalBillingCycle.MONTHLY);
        assertThat(command.getValue().rentPrice()).isEqualTo(500000L);
        assertThat(command.getValue().maintenanceFee()).isEqualTo(50000L);
        assertThat(command.getValue().startDate()).isEqualTo(LocalDate.of(2026, 7, 1));
    }

    @Test
    void invalidParkingBodiesDoNotReachApplication() throws Exception {
        List<Map<String, Object>> bodies = List.of(
                Map.of("contractType", "PARKING", "roomNumber", "주차"),
                Map.of("contractType", "PARKING", "parkingEnabled", false),
                Map.of("contractType", "PARKING", "vehicleNumber", "  "),
                Map.of("roomNumber", "101", "vehicleNumber", "12가3456"),
                Map.of("contractType", "OTHERS"));
        for (Map<String, Object> body : bodies) postTenant(body).andExpect(status().isBadRequest());
        verifyNoInteractions(tenantUseCase);
    }

    @Test
    void oldParkingPatchPreservesOmittedTypeAndClearVehicleFlag() throws Exception {
        mockMvc.perform(
                        patch("/v1/tenants/31")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"name\":\"수정\",\"roomNumber\":\"주차\",\"propertyId\":11,\"clearVehicleNumber\":true}"))
                .andExpect(status().isOk());
        ArgumentCaptor<UpdateTenantCommand> command = ArgumentCaptor.forClass(UpdateTenantCommand.class);
        verify(tenantUseCase).updateTenant(eq(1L), eq(31L), command.capture());
        assertThat(command.getValue().contractType()).isNull();
        assertThat(command.getValue().parkingEnabled()).isNull();
        assertThat(command.getValue().clearVehicleNumber()).isTrue();
        assertThat(command.getValue().roomNumber()).isEqualTo("주차");
    }

    private org.springframework.test.web.servlet.ResultActions postTenant(Map<String, Object> overrides)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>(Map.of(
                "name",
                "주차 이용자",
                "phone",
                "010-1234-5678",
                "rentPrice",
                100000,
                "depositAmount",
                0,
                "paymentDay",
                5,
                "startDate",
                "2026-07-01",
                "propertyId",
                11));
        body.putAll(overrides);
        JsonMapper json = JsonMapper.builder().build();
        return mockMvc.perform(post("/v1/tenants")
                .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }
}

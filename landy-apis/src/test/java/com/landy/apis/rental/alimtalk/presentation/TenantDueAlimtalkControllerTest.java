package com.landy.apis.rental.alimtalk.presentation;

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

import com.landy.apis.rental.tenant.presentation.TenantController;
import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.alimtalk.application.TenantAlimtalkUseCase;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkBulkResponse;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkResponse;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

@ExtendWith(MockitoExtension.class)
class TenantDueAlimtalkControllerTest {
    @Mock
    private AuthUseCase authUseCase;

    @Mock
    private TenantAlimtalkUseCase tenantAlimtalkUseCase;

    @Mock
    private TenantUseCase tenantUseCase;

    @Mock
    private TenantBillingQueryUseCase tenantBillingQueryUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        lenient().when(authUseCase.authenticate("other", false)).thenReturn(2L);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new TenantAlimtalkController(tenantAlimtalkUseCase),
                        new TenantController(tenantUseCase, tenantBillingQueryUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void togglesOneTenantAndPreservesTheRequestValue(boolean enabled) throws Exception {
        when(tenantAlimtalkUseCase.updateDueAlimtalk(eq(1L), eq(11L), any()))
                .thenReturn(new TenantDueAlimtalkResponse(11L, enabled));
        mockMvc.perform(patch("/v1/tenants/11/alimtalk")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dueAlimtalkEnabled\":" + enabled + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(11L))
                .andExpect(jsonPath("$.dueAlimtalkEnabled").value(enabled));
        ArgumentCaptor<TenantDueAlimtalkCommand> command = ArgumentCaptor.forClass(TenantDueAlimtalkCommand.class);
        verify(tenantAlimtalkUseCase).updateDueAlimtalk(eq(1L), eq(11L), command.capture());
        assertThat(command.getValue().dueAlimtalkEnabled()).isEqualTo(enabled);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void bulkPathDoesNotCollideWithTenantIdPath(boolean enabled) throws Exception {
        when(tenantAlimtalkUseCase.updateAllDueAlimtalk(eq(2L), any()))
                .thenReturn(new TenantDueAlimtalkBulkResponse(enabled, 1));
        mockMvc.perform(patch("/v1/tenants/alimtalk")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer other")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dueAlimtalkEnabled\":" + enabled + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(1))
                .andExpect(jsonPath("$.dueAlimtalkEnabled").value(enabled))
                .andExpect(jsonPath("$.tenantId").doesNotExist());
        ArgumentCaptor<TenantDueAlimtalkCommand> command = ArgumentCaptor.forClass(TenantDueAlimtalkCommand.class);
        verify(tenantAlimtalkUseCase).updateAllDueAlimtalk(eq(2L), command.capture());
        assertThat(command.getValue().dueAlimtalkEnabled()).isEqualTo(enabled);
        verifyNoInteractions(tenantUseCase, tenantBillingQueryUseCase);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/tenants/11/alimtalk", "/v1/tenants/alimtalk"})
    void rejectsMissingValueBeforeApplication(String path) throws Exception {
        mockMvc.perform(patch(path)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(tenantAlimtalkUseCase);
    }

    @Test
    void enablesOnCreateAndPreservesThePublicCommand() throws Exception {
        when(tenantUseCase.createTenant(eq(1L), any())).thenReturn(31L);
        mockMvc.perform(post("/v1/tenants")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"신규세입","roomNumber":"301","phone":"010-2222-3333",
                                "rentPrice":800000,"depositAmount":10000000,"paymentDay":10,
                                "startDate":"2026-09-01","propertyId":5,"dueAlimtalkEnabled":true}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(31L));
        ArgumentCaptor<CreateTenantCommand> command = ArgumentCaptor.forClass(CreateTenantCommand.class);
        verify(tenantUseCase).createTenant(eq(1L), command.capture());
        assertThat(command.getValue().dueAlimtalkEnabled()).isTrue();
        assertThat(command.getValue().propertyId()).isEqualTo(5L);
        assertThat(command.getValue().roomNumber()).isEqualTo("301");
        assertThat(command.getValue().rentPrice()).isEqualTo(800000L);
    }
}

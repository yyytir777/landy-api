package com.landy.apis.rental.alimtalk.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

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
import com.landy.usecases.rental.alimtalk.application.TenantAlimtalkUseCase;
import com.landy.usecases.rental.alimtalk.application.dto.AlimtalkPreviewResponse;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkResponse;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkBlockReason;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkStatus;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkType;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

@ExtendWith(MockitoExtension.class)
class TenantAlimtalkControllerTest {
    @Mock
    private AuthUseCase authUseCase;

    @Mock
    private TenantAlimtalkUseCase tenantAlimtalkUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new TenantAlimtalkController(tenantAlimtalkUseCase),
                        new RentalContractAlimtalkController(tenantAlimtalkUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void previewFillsBodyAndReturnsRawPhone() throws Exception {
        when(tenantAlimtalkUseCase.preview(1L, 11L, ExternalAlimtalkType.OVERDUE))
                .thenReturn(new AlimtalkPreviewResponse(
                        ExternalAlimtalkType.OVERDUE,
                        true,
                        null,
                        "2026-06",
                        1_000_000L,
                        105,
                        "010-1234-5678",
                        "101호 홍길동님, 임대료 1,000,000원이 미납 상태입니다. (105일 경과)",
                        null));
        mockMvc.perform(get("/v1/tenants/11/alimtalk/preview").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("OVERDUE"))
                .andExpect(jsonPath("$.sendable").value(true))
                .andExpect(jsonPath("$.blockedReason").doesNotExist())
                .andExpect(jsonPath("$.billingMonth").value("2026-06"))
                .andExpect(jsonPath("$.amount").value(1_000_000))
                .andExpect(jsonPath("$.daysOverdue").value(105))
                .andExpect(jsonPath("$.phone").value("010-1234-5678"))
                .andExpect(jsonPath("$.body").value("101호 홍길동님, 임대료 1,000,000원이 미납 상태입니다. (105일 경과)"))
                .andExpect(jsonPath("$.lastSend").doesNotExist());
        verify(tenantAlimtalkUseCase).preview(1L, 11L, ExternalAlimtalkType.OVERDUE);
    }

    @Test
    void rentalContractAliasReturnsCoveredRowsAndSendsTheConfirmationIdentity() throws Exception {
        String confirmationToken = "a".repeat(64);
        when(tenantAlimtalkUseCase.preview(1L, 11L, ExternalAlimtalkType.OVERDUE))
                .thenReturn(new AlimtalkPreviewResponse(
                        ExternalAlimtalkType.OVERDUE,
                        true,
                        null,
                        "2026-06",
                        1_600_000L,
                        105,
                        "010-1234-5678",
                        "전체 미납분 1,600,000원",
                        null,
                        "101호 가온님",
                        List.of(
                                new AlimtalkPreviewResponse.CoveredInstallment(
                                        "2026-06", LocalDate.of(2026, 6, 5), 1_000_000L, 400_000L, 600_000L),
                                new AlimtalkPreviewResponse.CoveredInstallment(
                                        "2026-08", LocalDate.of(2026, 8, 5), 1_000_000L, 0L, 1_000_000L)),
                        confirmationToken));
        mockMvc.perform(get("/v1/rental-contracts/11/alimtalk/preview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(1_600_000))
                .andExpect(jsonPath("$.subject").value("101호 가온님"))
                .andExpect(jsonPath("$.coveredInstallments[0].billingMonth").value("2026-06"))
                .andExpect(jsonPath("$.coveredInstallments[0].dueDate").value("2026-06-05"))
                .andExpect(jsonPath("$.coveredInstallments[0].chargeAmount").value(1_000_000))
                .andExpect(jsonPath("$.coveredInstallments[0].paidAmount").value(400_000))
                .andExpect(jsonPath("$.coveredInstallments[0].remainingAmount").value(600_000))
                .andExpect(jsonPath("$.coveredInstallments[1].billingMonth").value("2026-08"))
                .andExpect(jsonPath("$.confirmationToken").value(confirmationToken));
        when(tenantAlimtalkUseCase.sendOverdue(eq(1L), eq(11L), any()))
                .thenReturn(new SendOverdueAlimtalkResponse(21L, ExternalAlimtalkStatus.READY, "2026-06", 1_600_000L));
        mockMvc.perform(post("/v1/rental-contracts/11/alimtalk/overdue")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"billingMonth\":\"2026-06\",\"confirmationToken\":\"" + confirmationToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.amount").value(1_600_000));
        verify(tenantAlimtalkUseCase)
                .sendOverdue(1L, 11L, new SendOverdueAlimtalkCommand(YearMonth.of(2026, 6), confirmationToken));
    }

    @Test
    void previewDueReturnsThePublicBlockedReason() throws Exception {
        when(tenantAlimtalkUseCase.preview(1L, 11L, ExternalAlimtalkType.DUE))
                .thenReturn(new AlimtalkPreviewResponse(
                        ExternalAlimtalkType.DUE,
                        false,
                        ExternalAlimtalkBlockReason.NOT_DUE_TODAY,
                        null,
                        null,
                        null,
                        "010-1234-5678",
                        null,
                        null));
        mockMvc.perform(get("/v1/tenants/11/alimtalk/preview")
                        .param("type", "DUE")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("DUE"))
                .andExpect(jsonPath("$.sendable").value(false))
                .andExpect(jsonPath("$.blockedReason").value("NOT_DUE_TODAY"))
                .andExpect(jsonPath("$.phone").value("010-1234-5678"))
                .andExpect(jsonPath("$.body").doesNotExist());
        verify(tenantAlimtalkUseCase).preview(1L, 11L, ExternalAlimtalkType.DUE);
    }

    @Test
    void sendsOverdueAlimtalkWithTheConfirmedBillingMonth() throws Exception {
        when(tenantAlimtalkUseCase.sendOverdue(eq(1L), eq(11L), any()))
                .thenReturn(new SendOverdueAlimtalkResponse(21L, ExternalAlimtalkStatus.READY, "2026-06", 1_000_000L));
        mockMvc.perform(post("/v1/tenants/11/alimtalk/overdue")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"billingMonth\":\"2026-06\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alimtalkId").value(21L))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.billingMonth").value("2026-06"))
                .andExpect(jsonPath("$.amount").value(1_000_000));
        ArgumentCaptor<SendOverdueAlimtalkCommand> command = ArgumentCaptor.forClass(SendOverdueAlimtalkCommand.class);
        verify(tenantAlimtalkUseCase).sendOverdue(eq(1L), eq(11L), command.capture());
        assertThat(command.getValue().billingMonth()).isEqualTo(YearMonth.of(2026, 6));
    }

    @Test
    void previewReturnsTheLatestSendContract() throws Exception {
        when(tenantAlimtalkUseCase.preview(1L, 11L, ExternalAlimtalkType.OVERDUE))
                .thenReturn(new AlimtalkPreviewResponse(
                        ExternalAlimtalkType.OVERDUE,
                        false,
                        ExternalAlimtalkBlockReason.ALREADY_SENT,
                        "2026-06",
                        1_000_000L,
                        105,
                        "010-1234-5678",
                        null,
                        new AlimtalkPreviewResponse.LastSend(
                                ExternalAlimtalkType.OVERDUE,
                                ExternalAlimtalkStatus.READY,
                                LocalDateTime.of(2026, 9, 18, 12, 0))));
        mockMvc.perform(get("/v1/tenants/11/alimtalk/preview").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.blockedReason").value("ALREADY_SENT"))
                .andExpect(jsonPath("$.lastSend.type").value("OVERDUE"))
                .andExpect(jsonPath("$.lastSend.status").value("READY"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"billingMonth\":\"2026-13\"}",
                "{\"billingMonth\":\"2026-06\",\"confirmationToken\":\"changed\"}"
            })
    void rejectsMalformedConfirmationOrBillingMonthBeforeApplication(String body) throws Exception {
        mockMvc.perform(post("/v1/tenants/11/alimtalk/overdue")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(tenantAlimtalkUseCase);
    }
}

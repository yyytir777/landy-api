package com.landy.apis.rental.expense.presentation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.expense.application.ExpenseUseCase;
import com.landy.usecases.rental.expense.application.dto.CreateExpenseCommand;
import com.landy.usecases.rental.expense.application.dto.ExpenseRecurrenceResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseResponse;
import com.landy.usecases.rental.expense.application.dto.RecurrenceCommand;
import com.landy.usecases.rental.expense.application.dto.SaveExpenseCommand;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseScope;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;
import com.landy.usecases.rental.expense.application.type.ExternalRecurrenceFrequency;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

@ExtendWith(MockitoExtension.class)
class RecurringExpenseControllerTest {

    @Mock
    private AuthUseCase authUseCase;

    @Mock
    private ExpenseUseCase expenseUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        mockMvc = MockMvcBuilders.standaloneSetup(new ExpenseController(expenseUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver(), new PaginationArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void recurringCreationPreservesUnifiedIdAndNestedRecurrenceCommand() throws Exception {
        when(expenseUseCase.create(eq(1L), any())).thenReturn(41L);
        String body =
                "{\"type\":\"RECURRING\",\"propertyId\":11,\"amount\":100,\"spentAt\":\"2026-09-12\",\"category\":\"OTHER\",\"recurrence\":{\"frequency\":\"MONTHLY\",\"interval\":1,\"endDate\":null}}";
        mockMvc.perform(post("/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.expenseId").value(41))
                .andExpect(jsonPath("$.type").value("RECURRING"));
        RecurrenceCommand recurrence = new RecurrenceCommand(ExternalRecurrenceFrequency.MONTHLY, 1, null);
        SaveExpenseCommand expense = new SaveExpenseCommand(
                11L, null, 100L, LocalDate.of(2026, 9, 12), ExternalExpenseCategory.OTHER, null, recurrence);
        verify(expenseUseCase).create(1L, new CreateExpenseCommand(ExternalExpenseType.RECURRING, expense));
    }

    @Test
    void recurringDetailPreservesOccurrenceDateAndOriginalAnchor() throws Exception {
        LocalDate date = LocalDate.of(2026, 10, 31);
        ExpenseRecurrenceResponse recurrence = ExpenseRecurrenceResponse.of(
                ExternalRecurrenceFrequency.MONTHLY, 1, LocalDate.of(2026, 8, 31), LocalDate.of(2027, 8, 31));
        ExpenseResponse response = ExpenseResponse.of(
                ExternalExpenseType.RECURRING,
                41L,
                11L,
                "건물",
                null,
                null,
                100L,
                date,
                ExternalExpenseCategory.OTHER,
                null,
                date,
                recurrence);
        when(expenseUseCase.getExpense(1L, 41L, date)).thenReturn(response);
        mockMvc.perform(get("/v1/expenses")
                        .param("expenseId", "41")
                        .param("scheduledDate", "2026-10-31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("RECURRING"))
                .andExpect(jsonPath("$.scheduledDate").value("2026-10-31"))
                .andExpect(jsonPath("$.recurrence.anchorDate").value("2026-08-31"))
                .andExpect(jsonPath("$.recurrence.endDate").value("2027-08-31"));
        verify(expenseUseCase).getExpense(1L, 41L, date);
    }

    @Test
    void occurrenceReplacementPreservesDateScopeAndCommand() throws Exception {
        LocalDate date = LocalDate.of(2026, 10, 12);
        ExpenseResponse response = ExpenseResponse.of(
                ExternalExpenseType.RECURRING,
                41L,
                11L,
                "건물",
                null,
                null,
                200L,
                date,
                ExternalExpenseCategory.REPAIR_MAINTENANCE,
                "보수",
                date,
                null);
        when(expenseUseCase.replace(eq(1L), eq(41L), eq(date), eq(ExternalExpenseScope.THIS_OCCURRENCE), any()))
                .thenReturn(response);
        mockMvc.perform(
                        put("/v1/expenses")
                                .param("expenseId", "41")
                                .param("scheduledDate", "2026-10-12")
                                .param("scope", "THIS_OCCURRENCE")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"propertyId\":11,\"amount\":200,\"spentAt\":\"2026-10-12\",\"category\":\"REPAIR_MAINTENANCE\",\"title\":\"보수\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(200));
        verify(expenseUseCase)
                .replace(
                        1L,
                        41L,
                        date,
                        ExternalExpenseScope.THIS_OCCURRENCE,
                        new SaveExpenseCommand(
                                11L, null, 200L, date, ExternalExpenseCategory.REPAIR_MAINTENANCE, "보수", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"THIS_OCCURRENCE", "THIS_AND_FUTURE"})
    void occurrenceDeletionPreservesScopeAndNoContent(String scope) throws Exception {
        mockMvc.perform(delete("/v1/expenses")
                        .param("expenseId", "41")
                        .param("scheduledDate", "2026-10-12")
                        .param("scope", scope)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isNoContent());
        verify(expenseUseCase).delete(1L, 41L, LocalDate.of(2026, 10, 12), ExternalExpenseScope.valueOf(scope));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"amount\":100,\"spentAt\":\"2026-09-12\",\"category\":\"OTHER\"}",
                "{\"type\":\"RECURRING\",\"amount\":100,\"spentAt\":\"2026-09-12\",\"category\":\"OTHER\",\"recurrence\":{\"frequency\":\"MONTHLY\",\"interval\":0}}",
                "{\"type\":\"RECURRING\",\"amount\":100,\"spentAt\":\"2026-09-12\",\"category\":\"OTHER\",\"recurrence\":{\"frequency\":\"HOURLY\",\"interval\":1}}"
            })
    void validatesTypeAndNestedRecurrenceBeforeApplication(String body) throws Exception {
        mockMvc.perform(post("/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(expenseUseCase);
    }

    @Test
    void invalidOccurrenceDateIsRejectedBeforeApplication() throws Exception {
        mockMvc.perform(get("/v1/expenses")
                        .param("expenseId", "41")
                        .param("scheduledDate", "2026-02-30")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(expenseUseCase);
    }

    @Test
    void ruleReplacementForwardsNestedRecurrence() throws Exception {
        mockMvc.perform(
                        put("/v1/expenses")
                                .param("expenseId", "41")
                                .param("scheduledDate", "2026-10-12")
                                .param("scope", "THIS_AND_FUTURE")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"amount\":200,\"spentAt\":\"2026-10-12\",\"category\":\"OTHER\",\"recurrence\":{\"frequency\":\"MONTHLY\",\"interval\":2,\"endDate\":\"2027-10-12\"}}"))
                .andExpect(status().isOk());
        RecurrenceCommand recurrence =
                new RecurrenceCommand(ExternalRecurrenceFrequency.MONTHLY, 2, LocalDate.of(2027, 10, 12));
        verify(expenseUseCase)
                .replace(
                        1L,
                        41L,
                        LocalDate.of(2026, 10, 12),
                        ExternalExpenseScope.THIS_AND_FUTURE,
                        new SaveExpenseCommand(
                                null,
                                null,
                                200L,
                                LocalDate.of(2026, 10, 12),
                                ExternalExpenseCategory.OTHER,
                                null,
                                recurrence));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"type\":\"RECURRING\",\"spentAt\":\"2026-09-12\",\"category\":\"OTHER\",\"recurrence\":{\"frequency\":\"MONTHLY\",\"interval\":1}}",
                "{\"type\":\"RECURRING\",\"amount\":100,\"spentAt\":\"2026-09-12\",\"recurrence\":{\"frequency\":\"MONTHLY\",\"interval\":1}}"
            })
    void missingRequiredRecurringExpenseFieldsNeverReachApplication(String body) throws Exception {
        mockMvc.perform(post("/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(expenseUseCase);
    }
}

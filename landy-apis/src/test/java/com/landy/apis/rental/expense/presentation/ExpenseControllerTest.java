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
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;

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
import com.landy.usecases.rental.expense.application.dto.ExpenseListResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseResponse;
import com.landy.usecases.rental.expense.application.dto.ExpenseSummary;
import com.landy.usecases.rental.expense.application.dto.SaveExpenseCommand;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseType;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

@ExtendWith(MockitoExtension.class)
class ExpenseControllerTest {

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
    void expenseListKeepsFullRangeTotalsAndPublicPaginationShape() throws Exception {
        LocalDate date = LocalDate.of(2026, 9, 12);
        ExpenseResponse item = ExpenseResponse.of(
                ExternalExpenseType.ONCE,
                41L,
                11L,
                "공덕빌라",
                21L,
                "302",
                100L,
                date,
                ExternalExpenseCategory.REPAIR_MAINTENANCE,
                "도배",
                null,
                null);
        ExpenseSummary total = totals(300L, 2L, ExternalExpenseCategory.REPAIR_MAINTENANCE);
        ExpenseListResponse response = new ExpenseListResponse(
                LocalDate.of(2026, 9, 1),
                date,
                date,
                total,
                totals(0L, 0L, ExternalExpenseCategory.OTHER),
                List.of(item),
                1,
                1,
                true);
        when(expenseUseCase.getExpenses(
                        eq(1L), eq(YearMonth.of(2026, 9)), eq(null), eq(null), eq(null), eq(null), eq(null), any()))
                .thenReturn(response);
        mockMvc.perform(get("/v1/expenses")
                        .param("month", "2026-09")
                        .param("size", "1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.amount").value(300))
                .andExpect(jsonPath("$.summary.count").value(2))
                .andExpect(jsonPath("$.items[0].expenseId").value(41))
                .andExpect(jsonPath("$.items[0].propertyName").value("공덕빌라"))
                .andExpect(jsonPath("$.items[0].roomName").value("302"))
                .andExpect(jsonPath("$.items[0].type").value("ONCE"))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.hasNext").value(true));
    }

    @Test
    void createOneTimeTaxPreservesNullableLocationAndReturnsUnifiedId() throws Exception {
        when(expenseUseCase.create(eq(1L), any())).thenReturn(41L);
        String body = "{\"type\":\"ONCE\",\"amount\":100,\"spentAt\":\"2026-09-12\",\"category\":\"TAX\"}";
        mockMvc.perform(post("/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.expenseId").value(41))
                .andExpect(jsonPath("$.type").value("ONCE"));
        SaveExpenseCommand expense = new SaveExpenseCommand(
                null, null, 100L, LocalDate.of(2026, 9, 12), ExternalExpenseCategory.TAX, null, null);
        verify(expenseUseCase).create(1L, new CreateExpenseCommand(ExternalExpenseType.ONCE, expense));
    }

    @Test
    void putPreservesExplicitClearingAndOneTimeTarget() throws Exception {
        ExpenseResponse response = ExpenseResponse.of(
                ExternalExpenseType.ONCE,
                41L,
                null,
                null,
                null,
                null,
                200L,
                LocalDate.of(2026, 9, 12),
                ExternalExpenseCategory.TAX,
                null,
                null,
                null);
        when(expenseUseCase.replace(eq(1L), eq(41L), eq(null), eq(null), any())).thenReturn(response);
        mockMvc.perform(
                        put("/v1/expenses")
                                .param("expenseId", "41")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"propertyId\":null,\"roomId\":null,\"amount\":200,\"spentAt\":\"2026-09-12\",\"category\":\"TAX\",\"title\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(200))
                .andExpect(jsonPath("$.propertyId").doesNotExist())
                .andExpect(jsonPath("$.roomId").doesNotExist())
                .andExpect(jsonPath("$.title").doesNotExist());
        verify(expenseUseCase)
                .replace(
                        1L,
                        41L,
                        null,
                        null,
                        new SaveExpenseCommand(
                                null, null, 200L, LocalDate.of(2026, 9, 12), ExternalExpenseCategory.TAX, null, null));
    }

    @Test
    void deleteUsesUnifiedTargetAndNoContent() throws Exception {
        mockMvc.perform(delete("/v1/expenses")
                        .param("expenseId", "41")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isNoContent());
        verify(expenseUseCase).delete(1L, 41L, null, null);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"type\":\"ONCE\",\"amount\":0,\"spentAt\":\"2026-09-12\",\"category\":\"OTHER\"}",
                "{\"type\":\"ONCE\",\"amount\":1,\"spentAt\":\"2026-09-12\",\"category\":\"UNKNOWN\"}",
                "{\"amount\":1}",
                "{\"type\":\"ONCE\",\"amount\":100000000001,\"spentAt\":\"2026-09-12\",\"category\":\"OTHER\"}",
                "{\"type\":\"ONCE\",\"amount\":9223372036854775807,\"spentAt\":\"2026-09-12\",\"category\":\"OTHER\"}",
                "{\"type\":\"ONCE\",\"amount\":1,\"spentAt\":\"2026-02-30\",\"category\":\"OTHER\"}"
            })
    void validatesExpenseBodyBeforeApplication(String body) throws Exception {
        mockMvc.perform(post("/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(expenseUseCase);
    }

    @Test
    void rejectsLongTitleBeforeApplication() throws Exception {
        String body =
                "{\"type\":\"ONCE\",\"amount\":1,\"spentAt\":\"2026-09-12\",\"category\":\"OTHER\",\"title\":\"%s\"}"
                        .formatted("가".repeat(101));
        mockMvc.perform(post("/v1/expenses")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(expenseUseCase);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "expenseId=1&expenseId=1&scheduledDate=2026-09-12",
                "expenseId=1&type=RECURRING",
                "expenseId=1&month=2026-09",
                "expenseId=1&page=1",
                "expenseId=1&category=OTHER",
                "expenseId=1&expenseId=2",
                "expenseId=",
                "expenseId=&month=2026-09",
                "expenseId=invalid",
                "recurringExpenseId=1",
                "expenseId=1&scheduledDate=2026-09-12&month=2026-09",
                "expenseId=1&scheduledDate=2026-09-12&from=2026-09-01&to=2026-09-30",
                "expenseId=1&scheduledDate=2026-09-12&scheduledDate=2026-09-15",
                "scheduledDate=2026-09-12",
                "month=2026-09&scheduledDate=2026-09-12",
                "month=2026-09&scope=THIS_OCCURRENCE"
            })
    void rejectsAmbiguousHttpTargetsBeforeApplication(String query) throws Exception {
        mockMvc.perform(get("/v1/expenses?" + query).header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        verifyNoInteractions(expenseUseCase);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "expenseId=1&expenseId=999",
                "expenseId=1&type=RECURRING",
                "recurringExpenseId=1&scope=THIS_OCCURRENCE"
            })
    void rejectsInvalidHttpWriteTargetsBeforeApplication(String query) throws Exception {
        String body = "{\"amount\":999,\"spentAt\":\"2026-09-12\",\"category\":\"OTHER\"}";
        mockMvc.perform(put("/v1/expenses?" + query)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
        mockMvc.perform(delete("/v1/expenses?" + query).header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(expenseUseCase);
    }

    private ExpenseSummary totals(long amount, long count, ExternalExpenseCategory category) {
        List<ExpenseSummary.CategoryTotal> categories = Arrays.stream(ExternalExpenseCategory.values())
                .map(value -> ExpenseSummary.CategoryTotal.of(
                        value, value == category ? amount : 0L, value == category ? count : 0L))
                .toList();
        return ExpenseSummary.of(amount, count, categories);
    }
}

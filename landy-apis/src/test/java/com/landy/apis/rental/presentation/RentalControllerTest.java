package com.landy.apis.rental.presentation;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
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
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.databind.json.JsonMapper;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.application.RentalQueryUseCase;
import com.landy.usecases.rental.application.dto.RentalCalendarResponse;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.Comparison;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.ComparisonType;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.IncomeSummary;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.PeriodSummary;
import com.landy.usecases.rental.application.dto.RentalSummaryResponse.TrendPoint;
import com.landy.usecases.rental.application.type.RentalCalendarEventType;
import com.landy.usecases.rental.expense.application.dto.ExpenseSummary;
import com.landy.usecases.rental.expense.application.type.ExternalExpenseCategory;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingSummary;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

@ExtendWith(MockitoExtension.class)
class RentalControllerTest {

    @Mock
    private AuthUseCase authUseCase;

    @Mock
    private RentalQueryUseCase rentalQueryUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        mockMvc = MockMvcBuilders.standaloneSetup(new RentalController(rentalQueryUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver(), new PaginationArgumentResolver())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(JsonMapper.builder()
                        .changeDefaultPropertyInclusion(
                                inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))))
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void calendarReturnsPaymentAndEndWithConditionalFields() throws Exception {
        YearMonth month = YearMonth.of(2027, 1);
        LocalDate date = LocalDate.of(2027, 1, 5);
        TenantBillingSummary billing = TenantBillingSummary.of(
                500000L, 50000L, 550000L, 550000L, 0L, date, ExternalTenantCollectionStatus.PAID);
        RentalCalendarResponse response = new RentalCalendarResponse(
                month,
                11L,
                LocalDateTime.of(2026, 10, 27, 12, 0),
                List.of(
                        new RentalCalendarResponse.Event(
                                RentalCalendarEventType.PAYMENT_DUE,
                                date,
                                101L,
                                11L,
                                "101",
                                "홍길동",
                                YearMonth.of(2026, 12),
                                billing),
                        new RentalCalendarResponse.Event(
                                RentalCalendarEventType.CONTRACT_END, date, 101L, 11L, "101", "홍길동", null, null)));
        when(rentalQueryUseCase.getCalendar(1L, month, 11L)).thenReturn(response);
        mockMvc.perform(get("/v1/rental/calendar")
                        .param("month", "2027-01")
                        .param("propertyId", "11")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.month").value("2027-01"))
                .andExpect(jsonPath("$.propertyId").value(11))
                .andExpect(jsonPath("$.calculatedAt").value("2026-10-27T12:00:00"))
                .andExpect(jsonPath("$.items[0].eventType").value("PAYMENT_DUE"))
                .andExpect(jsonPath("$.items[0].eventDate").value("2027-01-05"))
                .andExpect(jsonPath("$.items[0].tenantId").value(101))
                .andExpect(jsonPath("$.items[0].propertyId").value(11))
                .andExpect(jsonPath("$.items[0].roomNumber").value("101"))
                .andExpect(jsonPath("$.items[0].name").value("홍길동"))
                .andExpect(jsonPath("$.items[0].billingMonth").value("2026-12"))
                .andExpect(jsonPath("$.items[0].billing.status").value("PAID"))
                .andExpect(jsonPath("$.items[1].eventType").value("CONTRACT_END"))
                .andExpect(jsonPath("$.items[1].billingMonth").doesNotExist())
                .andExpect(jsonPath("$.items[1].billing").doesNotExist());
        verify(rentalQueryUseCase).getCalendar(1L, month, 11L);
    }

    @Test
    void calendarWithoutPropertyOmitsFilterAndReturnsEmptyItems() throws Exception {
        YearMonth month = YearMonth.of(2026, 10);
        when(rentalQueryUseCase.getCalendar(1L, month, null))
                .thenReturn(new RentalCalendarResponse(month, null, LocalDateTime.of(2026, 10, 27, 12, 0), List.of()));
        mockMvc.perform(get("/v1/rental/calendar")
                        .param("month", "2026-10")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyId").doesNotExist())
                .andExpect(jsonPath("$.items").isEmpty());
        verify(rentalQueryUseCase).getCalendar(1L, month, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "2026-13", "2026-1", "invalid"})
    void calendarRejectsMalformedMonthBeforeApplication(String month) throws Exception {
        mockMvc.perform(get("/v1/rental/calendar")
                        .param("month", month)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        verifyNoInteractions(rentalQueryUseCase);
    }

    @Test
    void calendarRejectsMissingMonthAndMalformedPropertyBeforeApplication() throws Exception {
        mockMvc.perform(get("/v1/rental/calendar").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        mockMvc.perform(get("/v1/rental/calendar")
                        .param("month", "2026-10")
                        .param("propertyId", "invalid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        verifyNoInteractions(rentalQueryUseCase);
    }

    @Test
    void summaryKeepsPeriodsAmountsComparisonAndTrendContract() throws Exception {
        YearMonth month = YearMonth.of(2026, 9);
        LocalDate asOf = LocalDate.of(2026, 9, 12);
        IncomeSummary income = new IncomeSummary(300000L, 0L, 1L, 0L, 200000L, 0L);
        List<ExpenseSummary.CategoryTotal> categories = Arrays.stream(ExternalExpenseCategory.values())
                .map(category -> ExpenseSummary.CategoryTotal.of(
                        category,
                        category == ExternalExpenseCategory.OTHER ? 200L : 0L,
                        category == ExternalExpenseCategory.OTHER ? 1L : 0L))
                .toList();
        ExpenseSummary expenses = ExpenseSummary.of(200L, 1L, categories);
        PeriodSummary current = new PeriodSummary(month, month.atDay(1), asOf, asOf, income, expenses, 299800L);
        PeriodSummary previous = new PeriodSummary(
                month.minusMonths(1),
                LocalDate.of(2026, 8, 1),
                LocalDate.of(2026, 8, 12),
                asOf,
                income,
                expenses,
                299800L);
        Comparison comparison = new Comparison(ComparisonType.SAME_PERIOD, previous, 0L, 0L, 0L, List.of());
        RentalSummaryResponse response = new RentalSummaryResponse(
                month,
                11L,
                LocalDateTime.of(2026, 9, 12, 12, 0),
                current,
                comparison,
                List.of(new TrendPoint(month, 300000L, 200L, 299800L)));
        when(rentalQueryUseCase.getSummary(1L, month, 11L, 6)).thenReturn(response);
        mockMvc.perform(get("/v1/rental/summary")
                        .param("month", "2026-09")
                        .param("propertyId", "11")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.month").value("2026-09"))
                .andExpect(jsonPath("$.propertyId").value(11))
                .andExpect(jsonPath("$.current.paymentAsOfDate").value("2026-09-12"))
                .andExpect(jsonPath("$.current.income.amount").value(300000))
                .andExpect(jsonPath("$.current.income.unpaidAmount").value(200000))
                .andExpect(jsonPath("$.current.expense.amount").value(200))
                .andExpect(jsonPath("$.current.netAmount").value(299800))
                .andExpect(jsonPath("$.comparison.type").value("SAME_PERIOD"))
                .andExpect(jsonPath("$.comparison.previous.month").value("2026-08"))
                .andExpect(jsonPath("$.trend[0].netAmount").value(299800));
        verify(rentalQueryUseCase).getSummary(1L, month, 11L, 6);
    }

    @Test
    void summaryWithoutBuildingFilterUsesAuthenticatedOwner() throws Exception {
        mockMvc.perform(get("/v1/rental/summary")
                        .param("month", "2026-09")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk());
        verify(rentalQueryUseCase).getSummary(1L, YearMonth.of(2026, 9), null, 6);
    }

    @ParameterizedTest
    @ValueSource(ints = {6, 12, 24})
    void summaryPassesRequestedTrendMonths(int trendMonths) throws Exception {
        mockMvc.perform(get("/v1/rental/summary")
                        .param("month", "2026-09")
                        .param("trendMonths", Integer.toString(trendMonths))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk());
        verify(rentalQueryUseCase).getSummary(1L, YearMonth.of(2026, 9), null, trendMonths);
    }

    @Test
    void emptyTrendMonthsUsesSixMonths() throws Exception {
        mockMvc.perform(get("/v1/rental/summary")
                        .param("month", "2026-09")
                        .param("trendMonths", "")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk());
        verify(rentalQueryUseCase).getSummary(1L, YearMonth.of(2026, 9), null, 6);
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "6.5"})
    void malformedTrendMonthsDoesNotReachApplication(String trendMonths) throws Exception {
        mockMvc.perform(get("/v1/rental/summary")
                        .param("month", "2026-09")
                        .param("trendMonths", trendMonths)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        verifyNoInteractions(rentalQueryUseCase);
    }
}

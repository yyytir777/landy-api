package com.landy.apis.rental.tenant.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.databind.json.JsonMapper;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;
import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingRow;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingSummary;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

@ExtendWith(MockitoExtension.class)
class TenantBillingHistoryControllerTest {

    @Mock
    private TenantBillingQueryUseCase tenantBillingQueryUseCase;

    @Mock
    private TenantUseCase tenantUseCase;

    @InjectMocks
    private TenantController tenantController;

    @InjectMocks
    private RentalContractController rentalContractController;

    @Mock
    private AuthUseCase authUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        // 인증 자체는 별도 검증한다. 여기서는 실제 HTTP 인터셉터와 공개 인증 계약으로 요청자 ID 전달을 검증한다.
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        PaginationArgumentResolver pageableResolver = new PaginationArgumentResolver();
        // 공통 landy-runtime.yml의 non_null 설정으로 실제 API의 선택적 billing/payment 필드를 검증한다.
        JacksonJsonHttpMessageConverter jsonConverter = new JacksonJsonHttpMessageConverter(JsonMapper.builder()
                .changeDefaultPropertyInclusion(
                        inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL)));
        mockMvc = MockMvcBuilders.standaloneSetup(tenantController, rentalContractController)
                .setCustomArgumentResolvers(new AuthArgumentResolver(), pageableResolver)
                .setMessageConverters(jsonConverter)
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/tenants", "/v1/rental-contracts"})
    @DisplayName("납부 없는 청구와 청구 없는 납부를 월별 수납 목록으로 응답한다")
    void serializesOptionalBillingAndPaymentWithoutInventingPaymentIds(String path) throws Exception {
        TenantBillingSummary billing = new TenantBillingSummary(
                100_000L,
                10_000L,
                110_000L,
                0L,
                110_000L,
                LocalDate.of(2026, 8, 5),
                ExternalTenantCollectionStatus.OVERDUE);
        given(tenantBillingQueryUseCase.getBillings(eq(1L), eq(10L), any(), eq(false)))
                .willReturn(new TenantBillingListResponse(
                        10L,
                        LocalDateTime.of(2026, 9, 8, 12, 0),
                        List.of(
                                new TenantBillingRow(YearMonth.of(2026, 8), billing, null),
                                new TenantBillingRow(YearMonth.of(2026, 7), null, payment())),
                        1,
                        10,
                        false));

        mockMvc.perform(get(path + "/10/billings").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(10))
                .andExpect(jsonPath("$.calculatedAt").value("2026-09-08T12:00:00"))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].billingMonth").value("2026-08"))
                .andExpect(jsonPath("$.items[0].billing.totalMonthlyCharge").value(110_000))
                .andExpect(jsonPath("$.items[0].billing.paymentDueDate").value("2026-08-05"))
                .andExpect(jsonPath("$.items[0].billing.status").value("OVERDUE"))
                .andExpect(jsonPath("$.items[0].payment").doesNotExist())
                .andExpect(jsonPath("$.items[1].billing").doesNotExist())
                .andExpect(jsonPath("$.items[1].payment.paymentId").value(100))
                .andExpect(jsonPath("$.items[1].payment.amount").value(150_000))
                .andExpect(jsonPath("$.items[1].payment.rentAmount").value(140_000))
                .andExpect(jsonPath("$.items[1].payment.maintenanceAmount").value(10_000))
                .andExpect(jsonPath("$.items[1].payment.paymentSource").value("MANUAL"));

        ArgumentCaptor<PageQuery> pageable = ArgumentCaptor.forClass(PageQuery.class);
        verify(tenantBillingQueryUseCase).getBillings(eq(1L), eq(10L), pageable.capture(), eq(false));
        assertThat(pageable.getValue().pageIndex()).isZero();
        assertThat(pageable.getValue().size()).isEqualTo(10);
    }

    @ParameterizedTest
    @MethodSource("billingOptions")
    void forwardsIncludeNextMonthFromBothRoutes(String path, String option, boolean expected) throws Exception {
        given(tenantBillingQueryUseCase.getBillings(eq(1L), eq(10L), any(), eq(expected)))
                .willReturn(new TenantBillingListResponse(
                        10L, LocalDateTime.of(2026, 10, 27, 12, 0), List.of(), 1, 10, false));
        MockHttpServletRequestBuilder request =
                get(path + "/10/billings").header(HttpHeaders.AUTHORIZATION, "Bearer access");
        if (option != null) {
            request.param("includeNextMonth", option);
        }

        mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());

        verify(tenantBillingQueryUseCase).getBillings(eq(1L), eq(10L), any(), eq(expected));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/tenants", "/v1/rental-contracts"})
    void rejectsInvalidIncludeNextMonthBeforeQuery(String path) throws Exception {
        mockMvc.perform(get(path + "/10/billings")
                        .param("includeNextMonth", "invalid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));

        verifyNoInteractions(tenantBillingQueryUseCase);
    }

    private static Stream<Arguments> billingOptions() {
        return Stream.of("/v1/tenants", "/v1/rental-contracts")
                .flatMap(path -> Stream.of(
                        Arguments.of(path, null, false),
                        Arguments.of(path, "", false),
                        Arguments.of(path, "false", false),
                        Arguments.of(path, "true", true)));
    }

    private PaymentResponse payment() {
        return new PaymentResponse(
                100L,
                10L,
                YearMonth.of(2026, 7),
                LocalDate.of(2026, 7, 5),
                150_000L,
                140_000L,
                10_000L,
                ExternalPaymentSource.MANUAL,
                LocalDateTime.of(2026, 7, 5, 12, 0));
    }
}

package com.landy.apis.rental.tenant.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.apis.rental.alimtalk.presentation.RentalContractAlimtalkController;
import com.landy.apis.rental.alimtalk.presentation.TenantAlimtalkController;
import com.landy.apis.rental.contract.presentation.ContractPdfController;
import com.landy.apis.rental.contract.presentation.RentalContractPdfController;
import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.alimtalk.application.TenantAlimtalkUseCase;
import com.landy.usecases.rental.contract.application.ContractPdfDownloadUseCase;
import com.landy.usecases.rental.contract.application.dto.ContractPdfDownload;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.TenantSummaryResponse;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

/** 신구 경로가 같은 업무를 호출하되 HTTP 어휘와 등록 기본값을 섞지 않는지 검증한다. */
class RentalContractHttpCompatibilityTest {
    private final AuthUseCase auth = mock(AuthUseCase.class);
    private final TenantUseCase tenants = mock(TenantUseCase.class);
    private final TenantBillingQueryUseCase billing = mock(TenantBillingQueryUseCase.class);
    private final TenantAlimtalkUseCase alimtalk = mock(TenantAlimtalkUseCase.class);
    private final ContractPdfDownloadUseCase pdf = mock(ContractPdfDownloadUseCase.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(auth.authenticate("access", false)).thenReturn(7L);
        mvc = MockMvcBuilders.standaloneSetup(
                        new TenantController(tenants, billing), new RentalContractController(tenants, billing),
                        new TenantAlimtalkController(alimtalk), new RentalContractAlimtalkController(alimtalk),
                        new ContractPdfController(pdf), new RentalContractPdfController(pdf))
                .setCustomArgumentResolvers(new AuthArgumentResolver(), new PaginationArgumentResolver())
                .setControllerAdvice(
                        new LegacyTenantExceptionHandler(new GlobalExceptionHandler(false)),
                        new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(auth))
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1/tenants", "/v1/rental-contracts"})
    void everyTenantOperationIsAvailableOnBothPrefixes(String prefix) throws Exception {
        when(tenants.createTenant(eq(7L), any())).thenReturn(31L);
        when(pdf.download(7L, 31L)).thenReturn(new ContractPdfDownload(new byte[] {1}, "contract.pdf"));
        for (MockHttpServletRequestBuilder request : requests(prefix)) {
            MockHttpServletRequest metadata = request.buildRequest(new MockServletContext());
            int expected = metadata.getMethod().equals("DELETE") ? 204 : 200;
            if (metadata.getMethod().equals("POST") && metadata.getRequestURI().equals(prefix)) {
                expected = 201;
            }
            mvc.perform(request.header("Authorization", "Bearer access")).andExpect(status().is(expected));
        }
        verify(tenants).getTenants(7L, null);
        verify(tenants).getTenant(7L, 31L);
        verify(tenants).deleteTenant(7L, 31L);
        verify(pdf).download(7L, 31L);
    }

    @Test
    void newSummaryAndLegacySummaryUseTheSameAmountsWithDifferentFrequencyFields() throws Exception {
        when(billing.getTenantSummary(7L, 31L, YearMonth.of(2026, 3)))
                .thenReturn(new TenantSummaryResponse(
                        31L,
                        "2026-03",
                        LocalDateTime.of(2026, 3, 20, 12, 0),
                        ExternalTenantCollectionStatus.UNPAID,
                        0L,
                        8_000_000L,
                        50_000L,
                        8_050_000L,
                        5,
                        ExternalBillingTiming.PREPAID,
                        ExternalBillingCycle.ONE_TIME,
                        LocalDate.of(2026, 3, 20),
                        3_000_000L,
                        5_050_000L,
                        5_050_000L));
        mvc.perform(get("/v1/rental-contracts/31/summary")
                        .param("billingMonth", "2026-03")
                        .header("Authorization", "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(31))
                .andExpect(jsonPath("$.rentChargeFrequency").value("ONE_TIME"))
                .andExpect(jsonPath("$.rentBillingCycle").doesNotExist())
                .andExpect(jsonPath("$.remainingAmount").value(5_050_000));
        mvc.perform(get("/v1/tenants/31/summary")
                        .param("billingMonth", "2026-03")
                        .header("Authorization", "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rentBillingCycle").value("YEARLY"))
                .andExpect(jsonPath("$.rentChargeFrequency").doesNotExist())
                .andExpect(jsonPath("$.remainingAmount").value(5_050_000));
    }

    @ParameterizedTest
    @MethodSource("validFrequencyInputs")
    void postMapsOnlyTheSelectedHttpVocabulary(String prefix, String frequency, ExternalBillingCycle expected)
            throws Exception {
        when(tenants.createTenant(eq(7L), any())).thenReturn(31L);
        mvc.perform(json(post(prefix), createBody(frequency)).header("Authorization", "Bearer access"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value(31));
        ArgumentCaptor<CreateTenantCommand> command = ArgumentCaptor.forClass(CreateTenantCommand.class);
        verify(tenants).createTenant(eq(7L), command.capture());
        assertThat(command.getValue().rentBillingCycle()).isEqualTo(expected);
    }

    static Stream<Arguments> validFrequencyInputs() {
        return Stream.of(
                Arguments.of("/v1/tenants", "", ExternalBillingCycle.MONTHLY),
                Arguments.of("/v1/tenants", ",\"rentBillingCycle\":\"YEARLY\"", ExternalBillingCycle.ONE_TIME),
                Arguments.of(
                        "/v1/rental-contracts", ",\"rentChargeFrequency\":\"ONE_TIME\"", ExternalBillingCycle.ONE_TIME),
                Arguments.of(
                        "/v1/rental-contracts", ",\"rentChargeFrequency\":\"MONTHLY\"", ExternalBillingCycle.MONTHLY));
    }

    @ParameterizedTest
    @MethodSource("invalidFrequencyInputs")
    void postRejectsCrossVocabularyBeforeApplyingTheMonthlyDefault(String prefix, String frequency) throws Exception {
        mvc.perform(json(post(prefix), createBody(frequency)).header("Authorization", "Bearer access"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));
        verifyNoInteractions(tenants);
    }

    static Stream<Arguments> invalidFrequencyInputs() {
        return Stream.of(
                Arguments.of("/v1/rental-contracts", ""),
                Arguments.of("/v1/rental-contracts", ",\"rentChargeFrequency\":\"YEARLY\""),
                Arguments.of("/v1/rental-contracts", ",\"rentBillingCycle\":\"YEARLY\""),
                Arguments.of("/v1/rental-contracts", ",\"rentChargeFrequency\":\"ONE_TIME\",\"rentBillingCycle\":null"),
                Arguments.of("/v1/tenants", ",\"rentChargeFrequency\":\"ONE_TIME\""),
                Arguments.of("/v1/tenants", ",\"rentChargeFrequency\":null"),
                Arguments.of("/v1/tenants", ",\"rentBillingCycle\":\"ONE_TIME\""));
    }

    @Test
    void legacyStartDateErrorKeepsItsExistingTypeAndCanonicalRouteUsesTheNewType() throws Exception {
        when(tenants.updateTenant(eq(7L), eq(31L), any()))
                .thenThrow(BusinessException.of(ErrorCode.TENANT_ONE_TIME_START_DATE_IMMUTABLE));
        mvc.perform(json(patch("/v1/tenants/31"), "{\"startDate\":\"2026-03-21\"}")
                        .header("Authorization", "Bearer access"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.type").value("/problems/tenant-yearly-start-date-immutable"));
        mvc.perform(json(patch("/v1/rental-contracts/31"), "{\"startDate\":\"2026-03-21\"}")
                        .header("Authorization", "Bearer access"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.type").value("/problems/tenant-one-time-start-date-immutable"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"031-234-5678", "051-234-5678", "02-234-5678", "02-2345-6789", "044-2345-6789"})
    void bothContractRoutesAcceptRegionalPhonesForCreationAndUpdate(String phone) throws Exception {
        when(tenants.createTenant(eq(7L), any())).thenReturn(31L);
        for (String prefix : List.of("/v1/tenants", "/v1/rental-contracts")) {
            String frequency = prefix.equals("/v1/tenants")
                    ? ",\"rentBillingCycle\":\"MONTHLY\""
                    : ",\"rentChargeFrequency\":\"MONTHLY\"";
            mvc.perform(json(post(prefix), createBody(frequency).replace("010-1234-5678", phone))
                            .header("Authorization", "Bearer access"))
                    .andExpect(status().isCreated());
            mvc.perform(json(patch(prefix + "/31"), "{\"phone\":\"" + phone + "\"}")
                            .header("Authorization", "Bearer access"))
                    .andExpect(status().isOk());
        }
        ArgumentCaptor<CreateTenantCommand> create = ArgumentCaptor.forClass(CreateTenantCommand.class);
        ArgumentCaptor<UpdateTenantCommand> update = ArgumentCaptor.forClass(UpdateTenantCommand.class);
        verify(tenants, times(2)).createTenant(eq(7L), create.capture());
        verify(tenants, times(2)).updateTenant(eq(7L), eq(31L), update.capture());
        assertThat(create.getAllValues()).extracting(CreateTenantCommand::phone).containsExactly(phone, phone);
        assertThat(update.getAllValues()).extracting(UpdateTenantCommand::phone).containsExactly(phone, phone);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0311234567", "034-234-5678", "031-23-4567", "010-234-5678"})
    void bothRoutesRejectMalformedPhonesBeforeCallingTheUseCase(String phone) throws Exception {
        for (String prefix : List.of("/v1/tenants", "/v1/rental-contracts")) {
            String frequency = prefix.equals("/v1/tenants")
                    ? ",\"rentBillingCycle\":\"MONTHLY\""
                    : ",\"rentChargeFrequency\":\"MONTHLY\"";
            mvc.perform(json(post(prefix), createBody(frequency).replace("010-1234-5678", phone))
                            .header("Authorization", "Bearer access"))
                    .andExpect(status().isBadRequest());
            mvc.perform(json(patch(prefix + "/31"), "{\"phone\":\"" + phone + "\"}")
                            .header("Authorization", "Bearer access"))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(tenants);
    }

    private List<MockHttpServletRequestBuilder> requests(String prefix) {
        String frequency = prefix.equals("/v1/tenants")
                ? ",\"rentBillingCycle\":\"YEARLY\""
                : ",\"rentChargeFrequency\":\"ONE_TIME\"";
        return List.of(
                get(prefix),
                json(post(prefix), createBody(frequency)),
                get(prefix + "/room-availability").param("roomNumber", "101").param("startDate", "2026-03-20"),
                get(prefix + "/31"),
                json(patch(prefix + "/31"), "{\"name\":\"수정\"}"),
                delete(prefix + "/31"),
                get(prefix + "/31/summary").param("billingMonth", "2026-03"),
                get(prefix + "/31/collection"),
                get(prefix + "/31/billings"),
                json(patch(prefix + "/31/notification"), "{\"notifyEnabled\":false}"),
                json(patch(prefix + "/31/alimtalk"), "{\"dueAlimtalkEnabled\":false}"),
                json(patch(prefix + "/alimtalk"), "{\"dueAlimtalkEnabled\":false}"),
                get(prefix + "/31/alimtalk/preview"),
                json(post(prefix + "/31/alimtalk/overdue"), "{\"billingMonth\":\"2026-03\"}"),
                get(prefix + "/31/contract.pdf"));
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String createBody(String frequency) {
        return "{\"name\":\"홍길동\",\"roomNumber\":\"101\",\"phone\":\"010-1234-5678\","
                + "\"rentPrice\":8000000,\"maintenanceFee\":50000,\"depositAmount\":0,\"paymentDay\":5,"
                + "\"startDate\":\"2026-03-20\",\"endDate\":\"2026-11-19\"" + frequency + "}";
    }
}

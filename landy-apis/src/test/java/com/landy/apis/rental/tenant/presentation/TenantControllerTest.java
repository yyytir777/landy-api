package com.landy.apis.rental.tenant.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.TenantCollectionResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantOutstandingBilling;
import com.landy.usecases.rental.tenant.application.dto.TenantRoomAvailabilityResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantSummaryResponse;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

@ExtendWith(MockitoExtension.class)
class TenantControllerTest {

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
    @CsvSource({
        "POST,true,true", "POST,false,false", "POST,null,false", "POST,omitted,false",
        "PATCH,true,true", "PATCH,false,false", "PATCH,null,false", "PATCH,omitted,false"
    })
    void overlapApprovalIsExplicitAndDefaultsToFalse(String method, String input, boolean expected) throws Exception {
        if ("POST".equals(method)) {
            when(tenantUseCase.createTenant(eq(1L), any())).thenReturn(31L);
        }
        String base = tenantNameBody(method, "홍길동");
        String body = "omitted".equals(input)
                ? base
                : base.substring(0, base.length() - 1) + ",\"allowContractOverlap\":" + input + "}";
        MockHttpServletRequestBuilder request = "POST".equals(method) ? post("/v1/tenants") : patch("/v1/tenants/31");
        mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().is("POST".equals(method) ? 201 : 200));
        if ("POST".equals(method)) {
            ArgumentCaptor<CreateTenantCommand> command = ArgumentCaptor.forClass(CreateTenantCommand.class);
            verify(tenantUseCase).createTenant(eq(1L), command.capture());
            assertThat(command.getValue().allowContractOverlap()).isEqualTo(expected);
        } else {
            ArgumentCaptor<UpdateTenantCommand> command = ArgumentCaptor.forClass(UpdateTenantCommand.class);
            verify(tenantUseCase).updateTenant(eq(1L), eq(31L), command.capture());
            assertThat(command.getValue().allowContractOverlap()).isEqualTo(expected);
        }
    }

    @ParameterizedTest
    @CsvSource({"POST,a", "PATCH,a", "POST,😀", "PATCH,😀"})
    void tenantNameAtTheStorageLimitReachesTheApplication(String method, String character) throws Exception {
        String name = character.repeat(255);
        if ("POST".equals(method)) {
            when(tenantUseCase.createTenant(eq(1L), any())).thenReturn(31L);
        }
        MockHttpServletRequestBuilder request = "POST".equals(method) ? post("/v1/tenants") : patch("/v1/tenants/31");

        mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tenantNameBody(method, name)))
                .andExpect(status().is("POST".equals(method) ? 201 : 200));

        if ("POST".equals(method)) {
            ArgumentCaptor<CreateTenantCommand> command = ArgumentCaptor.forClass(CreateTenantCommand.class);
            verify(tenantUseCase).createTenant(eq(1L), command.capture());
            assertThat(command.getValue().name()).isEqualTo(name);
        } else {
            ArgumentCaptor<UpdateTenantCommand> command = ArgumentCaptor.forClass(UpdateTenantCommand.class);
            verify(tenantUseCase).updateTenant(eq(1L), eq(31L), command.capture());
            assertThat(command.getValue().name()).isEqualTo(name);
        }
    }

    @ParameterizedTest
    @CsvSource({"POST,a", "PATCH,a", "POST,😀", "PATCH,😀"})
    void oversizedTenantNameIsRejectedBeforeTheApplication(String method, String character) throws Exception {
        MockHttpServletRequestBuilder request = "POST".equals(method) ? post("/v1/tenants") : patch("/v1/tenants/31");

        mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tenantNameBody(method, character.repeat(256))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));

        verifyNoInteractions(tenantUseCase);
    }

    private String tenantNameBody(String method, String name) {
        return "POST".equals(method)
                ? "{\"name\":\"" + name
                        + "\",\"roomNumber\":\"101\",\"phone\":\"010-1234-5678\",\"rentPrice\":500000,"
                        + "\"depositAmount\":0,\"paymentDay\":5,\"startDate\":\"2026-01-01\"}"
                : "{\"name\":\"" + name + "\"}";
    }

    @Test
    void getRoomAvailabilityPreservesInclusiveDatesAndExcludedTenant() throws Exception {
        LocalDate start = LocalDate.of(2026, 7, 1);
        LocalDate end = LocalDate.of(2026, 7, 31);
        when(tenantUseCase.getRoomAvailability(1L, 11L, "101", start, end, 31L))
                .thenReturn(new TenantRoomAvailabilityResponse(true));
        mockMvc.perform(get("/v1/tenants/room-availability")
                        .param("propertyId", "11")
                        .param("roomNumber", "101")
                        .param("startDate", "2026-07-01")
                        .param("endDate", "2026-07-31")
                        .param("excludeTenantId", "31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true));
        verify(tenantUseCase).getRoomAvailability(1L, 11L, "101", start, end, 31L);
    }

    @Test
    void openEndedAvailabilityPassesNullEndDateAndExclusion() throws Exception {
        LocalDate start = LocalDate.of(2026, 7, 1);
        when(tenantUseCase.getRoomAvailability(1L, 11L, "101", start, null, null))
                .thenReturn(new TenantRoomAvailabilityResponse(false));
        mockMvc.perform(get("/v1/tenants/room-availability")
                        .param("propertyId", "11")
                        .param("roomNumber", "101")
                        .param("startDate", "2026-07-01")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false));
    }

    @Test
    void getTenantSummaryPreservesSelectedMonthAndPublicAmounts() throws Exception {
        TenantSummaryResponse response = new TenantSummaryResponse(
                31L,
                "2026-07",
                LocalDateTime.of(2026, 7, 10, 12, 0),
                ExternalTenantCollectionStatus.UNPAID,
                20000000L,
                1000000L,
                0L,
                1000000L,
                5,
                ExternalBillingTiming.PREPAID,
                ExternalBillingCycle.MONTHLY,
                LocalDate.of(2026, 7, 5),
                400000L,
                600000L,
                600000L);
        when(tenantBillingQueryUseCase.getTenantSummary(1L, 31L, YearMonth.of(2026, 7)))
                .thenReturn(response);
        mockMvc.perform(get("/v1/tenants/31/summary")
                        .param("billingMonth", "2026-07")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(31))
                .andExpect(jsonPath("$.billingMonth").value("2026-07"))
                .andExpect(jsonPath("$.calculatedAt").value("2026-07-10T12:00:00"))
                .andExpect(jsonPath("$.status").value("UNPAID"))
                .andExpect(jsonPath("$.depositAmount").value(20000000))
                .andExpect(jsonPath("$.rentAmount").value(1000000))
                .andExpect(jsonPath("$.paidAmount").value(400000))
                .andExpect(jsonPath("$.remainingAmount").value(600000))
                .andExpect(jsonPath("$.statusAmount").value(600000));
    }

    @Test
    void getTenantCollectionPreservesOutstandingBillingShape() throws Exception {
        TenantOutstandingBilling june = TenantOutstandingBilling.of(
                "2026-06",
                LocalDate.of(2026, 6, 5),
                ExternalTenantCollectionStatus.OVERDUE,
                1000000L,
                0L,
                1000000L,
                0L,
                1000000L,
                35);
        TenantOutstandingBilling july = TenantOutstandingBilling.of(
                "2026-07",
                LocalDate.of(2026, 7, 5),
                ExternalTenantCollectionStatus.UNPAID,
                1000000L,
                0L,
                1000000L,
                400000L,
                600000L,
                5);
        TenantCollectionResponse response = new TenantCollectionResponse(
                31L,
                LocalDateTime.of(2026, 7, 10, 12, 0),
                ExternalTenantCollectionStatus.OVERDUE,
                1600000L,
                1600000L,
                0L,
                2,
                35,
                List.of(june, july));
        when(tenantBillingQueryUseCase.getTenantCollection(1L, 31L)).thenReturn(response);
        mockMvc.perform(get("/v1/tenants/31/collection").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OVERDUE"))
                .andExpect(jsonPath("$.outstandingAmount").value(1600000))
                .andExpect(jsonPath("$.outstandingMonthCount").value(2))
                .andExpect(jsonPath("$.outstandingBillings[0].billingMonth").value("2026-06"))
                .andExpect(jsonPath("$.outstandingBillings[0].paymentDueDate").value("2026-06-05"))
                .andExpect(jsonPath("$.outstandingBillings[1].paidAmount").value(400000));
    }

    @Test
    void invalidBillingMonthDoesNotReachApplication() throws Exception {
        mockMvc.perform(get("/v1/tenants/31/summary")
                        .param("billingMonth", "2026-7")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        verifyNoInteractions(tenantBillingQueryUseCase);
    }

    @Test
    void clearEndDateAndRemovedBillingTimingPreservePatchCommand() throws Exception {
        mockMvc.perform(patch("/v1/tenants/31")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clearEndDate\":true,\"billingTiming\":\"POSTPAID\"}"))
                .andExpect(status().isOk());
        ArgumentCaptor<UpdateTenantCommand> command = ArgumentCaptor.forClass(UpdateTenantCommand.class);
        verify(tenantUseCase).updateTenant(eq(1L), eq(31L), command.capture());
        assertThat(command.getValue().clearEndDate()).isTrue();
        assertThat(command.getValue().endDate()).isNull();
        assertThat(command.getValue().rentPrice()).isNull();
    }
}

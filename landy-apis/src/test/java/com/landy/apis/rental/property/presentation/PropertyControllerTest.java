package com.landy.apis.rental.property.presentation;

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

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.property.application.PropertyUseCase;
import com.landy.usecases.rental.property.application.dto.CreatePropertyCommand;
import com.landy.usecases.rental.property.application.dto.CreatePropertyResponse;
import com.landy.usecases.rental.property.application.dto.PropertySummaryResponse;
import com.landy.usecases.rental.property.application.dto.PropertyTenantSummary;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

@ExtendWith(MockitoExtension.class)
class PropertyControllerTest {

    @Mock
    private AuthUseCase authUseCase;

    @Mock
    private PropertyUseCase propertyUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        mockMvc = MockMvcBuilders.standaloneSetup(new PropertyController(propertyUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver(), new PaginationArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"name\":\"신규 건물\",\"address\":\"서울\"}", "{\"name\":\"신규 건물\",\"address\":null}"})
    void createPropertyPreservesAddressAndAuthenticatedOwner(String body) throws Exception {
        when(propertyUseCase.createProperty(eq(1L), any())).thenReturn(CreatePropertyResponse.of(12L));
        mockMvc.perform(post("/v1/properties")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.propertyId").value(12));
        ArgumentCaptor<CreatePropertyCommand> command = ArgumentCaptor.forClass(CreatePropertyCommand.class);
        verify(propertyUseCase).createProperty(eq(1L), command.capture());
        assertThat(command.getValue().name()).isEqualTo("신규 건물");
        assertThat(command.getValue().address()).isEqualTo(body.contains("null") ? null : "서울");
    }

    @Test
    void getPropertySummaryPreservesPublicTotalsAndBillingMonth() throws Exception {
        LocalDateTime calculatedAt = LocalDateTime.of(2026, 7, 10, 12, 0);
        PropertySummaryResponse response = new PropertySummaryResponse(
                11L, "2026-07", calculatedAt, 10000000L, 550000L, 200000L, 150000L, 100000L, 100000L, List.of());
        when(propertyUseCase.getPropertySummary(1L, 11L, YearMonth.of(2026, 7))).thenReturn(response);
        mockMvc.perform(get("/v1/properties/11/summary")
                        .param("billingMonth", "2026-07")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyId").value(11))
                .andExpect(jsonPath("$.billingMonth").value("2026-07"))
                .andExpect(jsonPath("$.depositTotalAmount").value(10000000))
                .andExpect(jsonPath("$.totalAmount").value(550000))
                .andExpect(jsonPath("$.paidAmount").value(200000))
                .andExpect(jsonPath("$.unpaidAmount").value(150000))
                .andExpect(jsonPath("$.scheduledAmount").value(100000))
                .andExpect(jsonPath("$.overdueAmount").value(100000));
        verify(propertyUseCase).getPropertySummary(1L, 11L, YearMonth.of(2026, 7));
    }

    @Test
    void invalidBillingMonthReturnsBadRequestBeforeApplication() throws Exception {
        mockMvc.perform(get("/v1/properties/11/summary")
                        .param("billingMonth", "invalid")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(propertyUseCase);
    }

    @ParameterizedTest
    @CsvSource({"summary,rentBillingCycle,YEARLY", "billing-summary,rentChargeFrequency,ONE_TIME"})
    void summaryRoutesKeepNestedContractsInTheirOwnHttpVocabulary(String path, String field, String value)
            throws Exception {
        PropertyTenantSummary tenant = PropertyTenantSummary.of(
                31L,
                11L,
                "101",
                "홍길동",
                ExternalTenantCollectionStatus.PAID,
                0L,
                0L,
                5,
                ExternalBillingTiming.PREPAID,
                ExternalBillingCycle.ONE_TIME,
                java.time.LocalDate.of(2026, 7, 5),
                0,
                8_000_000L,
                50_000L,
                50_000L,
                ExternalContractType.ROOM,
                false,
                null);
        when(propertyUseCase.getPropertySummary(1L, 11L, YearMonth.of(2026, 7)))
                .thenReturn(new PropertySummaryResponse(
                        11L,
                        "2026-07",
                        LocalDateTime.of(2026, 7, 10, 12, 0),
                        0L,
                        50_000L,
                        50_000L,
                        0L,
                        0L,
                        0L,
                        List.of(tenant)));
        mockMvc.perform(get("/v1/properties/11/" + path)
                        .param("billingMonth", "2026-07")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenants[0].tenantId").value(31))
                .andExpect(jsonPath("$.tenants[0]." + field).value(value))
                .andExpect(jsonPath("$.tenants[0].totalMonthlyCharge").value(50_000));
    }

    @Test
    void updatePropertyRejectsNullName() throws Exception {
        mockMvc.perform(patch("/v1/properties/11")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":null}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(propertyUseCase);
    }

    @ParameterizedTest
    @CsvSource({"POST,a", "PATCH,a", "POST,😀", "PATCH,😀"})
    void propertyNameAndAddressAtTheStorageLimitReachTheApplication(String method, String character) throws Exception {
        String name = character.repeat(255);
        String address = character.repeat(255);
        if ("POST".equals(method)) {
            when(propertyUseCase.createProperty(eq(1L), any())).thenReturn(CreatePropertyResponse.of(12L));
        }

        MockHttpServletRequestBuilder request =
                "POST".equals(method) ? post("/v1/properties") : patch("/v1/properties/11");
        mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"address\":\"" + address + "\"}"))
                .andExpect(status().is("POST".equals(method) ? 201 : 200));

        if ("POST".equals(method)) {
            ArgumentCaptor<CreatePropertyCommand> command = ArgumentCaptor.forClass(CreatePropertyCommand.class);
            verify(propertyUseCase).createProperty(eq(1L), command.capture());
            assertThat(command.getValue()).isEqualTo(new CreatePropertyCommand(name, address));
        } else {
            ArgumentCaptor<UpdatePropertyCommand> command = ArgumentCaptor.forClass(UpdatePropertyCommand.class);
            verify(propertyUseCase).updateProperty(eq(1L), eq(11L), command.capture());
            assertThat(command.getValue()).isEqualTo(new UpdatePropertyCommand(name, address));
        }
    }

    @ParameterizedTest
    @CsvSource({
        "POST,name,a", "POST,address,a", "PATCH,name,a", "PATCH,address,a",
        "POST,name,😀", "POST,address,😀", "PATCH,name,😀", "PATCH,address,😀"
    })
    void oversizedPropertyFieldIsRejectedBeforeTheApplication(String method, String field, String character)
            throws Exception {
        String oversized = character.repeat(256);
        String name = "name".equals(field) ? oversized : "건물";
        String address = "address".equals(field) ? oversized : "주소";
        MockHttpServletRequestBuilder request =
                "POST".equals(method) ? post("/v1/properties") : patch("/v1/properties/11");

        mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"address\":\"" + address + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));

        verifyNoInteractions(propertyUseCase);
    }

    @Test
    void patchDistinguishesOmittedAddressFromExplicitRemoval() throws Exception {
        mockMvc.perform(patch("/v1/properties/11")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"이름\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/v1/properties/11")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"이름\",\"address\":null}"))
                .andExpect(status().isOk());
        ArgumentCaptor<UpdatePropertyCommand> commands = ArgumentCaptor.forClass(UpdatePropertyCommand.class);
        verify(propertyUseCase, org.mockito.Mockito.times(2)).updateProperty(eq(1L), eq(11L), commands.capture());
        assertThat(commands.getAllValues().get(0).addressProvided()).isFalse();
        assertThat(commands.getAllValues().get(1).addressProvided()).isTrue();
        assertThat(commands.getAllValues().get(1).address()).isNull();
    }

    @Test
    void createReturnsOnlyPropertyId() throws Exception {
        when(propertyUseCase.createProperty(eq(1L), any())).thenReturn(CreatePropertyResponse.of(12L));
        mockMvc.perform(post("/v1/properties")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"건물\"}"))
                .andExpect(status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .json("{\"propertyId\":12}", org.springframework.test.json.JsonCompareMode.STRICT));
    }
}

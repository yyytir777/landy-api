package com.landy.apis.maintenance.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.maintenance.application.MaintenanceRequestUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenanceComparisonResponse;
import com.landy.usecases.maintenance.application.dto.MaintenanceCounts;
import com.landy.usecases.maintenance.application.dto.MaintenanceDraftCommand;
import com.landy.usecases.maintenance.application.dto.MaintenanceQuoteDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestDetail;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestInfo;
import com.landy.usecases.maintenance.application.dto.MaintenanceRequestListResponse;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceCategory;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceQuoteType;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceRequestStatus;
import com.landy.usecases.maintenance.application.type.ExternalMaintenanceTiming;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

@ExtendWith(MockitoExtension.class)
class MaintenanceRequestControllerTest {

    @Mock
    private AuthUseCase authUseCase;

    @Mock
    private MaintenanceRequestUseCase maintenanceRequestUseCase;

    private MockMvc mvc;

    @BeforeEach
    void setup() {
        lenient().when(authUseCase.authenticate("owner", false)).thenReturn(1L);
        lenient().when(authUseCase.authenticate("other", false)).thenReturn(2L);
        mvc = MockMvcBuilders.standaloneSetup(
                        new MaintenanceRequestController(maintenanceRequestUseCase),
                        new MaintenanceQuoteController(maintenanceRequestUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void emptyDraftPassesOptionalValuesAsACommandAndReturnsDetail() throws Exception {
        given(maintenanceRequestUseCase.create(eq(1L), any())).willReturn(11L);
        given(maintenanceRequestUseCase.detail(1L, 11L)).willReturn(detail(ExternalMaintenanceRequestStatus.DRAFT));
        mvc.perform(post("/v1/maintenance-requests")
                        .header("Authorization", "Bearer owner")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.request.requestId").value(11))
                .andExpect(jsonPath("$.request.status").value("DRAFT"));
        ArgumentCaptor<MaintenanceDraftCommand> command = ArgumentCaptor.forClass(MaintenanceDraftCommand.class);
        verify(maintenanceRequestUseCase).create(eq(1L), command.capture());
        assertThat(command.getValue().draftVendorIds()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\"title\":\"청소 요청\",\"areaName\":\"역삼동\","})
    void createAndReplaceAcceptTheSameEditableFieldsFromNewAndOlderClients(String legacyFields) throws Exception {
        given(maintenanceRequestUseCase.create(eq(1L), any())).willReturn(11L);
        given(maintenanceRequestUseCase.detail(1L, 11L)).willReturn(detail(ExternalMaintenanceRequestStatus.DRAFT));
        String draft = """
                {%s"category":"CLEANING","description":"주방과 욕실 전체 청소가 필요합니다",
                 "addressSnapshot":"상세주소 비공개","locationDetail":"2층","preferredTiming":"ASAP","vendorIds":[31]}
                """.formatted(legacyFields);
        mvc.perform(post("/v1/maintenance-requests")
                        .header("Authorization", "Bearer owner")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(draft))
                .andExpect(status().isCreated());
        mvc.perform(patch("/v1/maintenance-requests/11")
                        .header("Authorization", "Bearer owner")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(draft))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.request.title").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.request.areaName").doesNotHaveJsonPath());
        ArgumentCaptor<MaintenanceDraftCommand> command = ArgumentCaptor.forClass(MaintenanceDraftCommand.class);
        verify(maintenanceRequestUseCase).create(eq(1L), command.capture());
        verify(maintenanceRequestUseCase).replace(1L, 11L, command.getValue());
        assertThat(command.getValue().category()).isEqualTo(ExternalMaintenanceCategory.CLEANING);
        assertThat(command.getValue().preferredTiming()).isEqualTo(ExternalMaintenanceTiming.ASAP);
        assertThat(command.getValue().addressSnapshot()).isEqualTo("상세주소 비공개");
        assertThat(command.getValue().locationDetail()).isEqualTo("2층");
        assertThat(command.getValue().draftVendorIds()).containsExactly(31L);
    }

    @Test
    void ownershipAndSubmissionErrorsKeepTheirHttpStatus() throws Exception {
        given(maintenanceRequestUseCase.detail(2L, 11L))
                .willThrow(BusinessException.of(ErrorCode.MAINTENANCE_FORBIDDEN));
        doThrow(BusinessException.of(ErrorCode.MAINTENANCE_VALIDATION_FAILED))
                .when(maintenanceRequestUseCase)
                .submit(1L, 11L);
        mvc.perform(get("/v1/maintenance-requests/11").header("Authorization", "Bearer other"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/v1/maintenance-requests/11/submit").header("Authorization", "Bearer owner"))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(delete("/v1/maintenance-requests/11").header("Authorization", "Bearer owner"))
                .andExpect(status().isNoContent());
        verify(maintenanceRequestUseCase).delete(1L, 11L);
    }

    @Test
    void defaultAndFarBeyondLastPageArePassedWithoutOverflow() throws Exception {
        given(maintenanceRequestUseCase.list(1L, 1, 20))
                .willReturn(new MaintenanceRequestListResponse(List.of(), 1, 20, false));
        given(maintenanceRequestUseCase.list(1L, Integer.MAX_VALUE, 100))
                .willReturn(new MaintenanceRequestListResponse(List.of(), Integer.MAX_VALUE, 100, false));
        given(maintenanceRequestUseCase.list(1L, 0, 20)).willThrow(BusinessException.of(ErrorCode.QUERY_PARAM_INVALID));
        mvc.perform(get("/v1/maintenance-requests").header("Authorization", "Bearer owner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1));
        mvc.perform(get("/v1/maintenance-requests")
                        .header("Authorization", "Bearer owner")
                        .param("page", "2147483647")
                        .param("size", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.hasNext").value(false));
        verify(maintenanceRequestUseCase).list(1L, Integer.MAX_VALUE, 100);
        mvc.perform(get("/v1/maintenance-requests")
                        .header("Authorization", "Bearer owner")
                        .param("page", "0"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void submitAndCloseReturnTheLatestPublicDetail() throws Exception {
        given(maintenanceRequestUseCase.detail(1L, 11L))
                .willReturn(
                        detail(ExternalMaintenanceRequestStatus.COLLECTING),
                        detail(ExternalMaintenanceRequestStatus.CLOSED));
        mvc.perform(post("/v1/maintenance-requests/11/submit").header("Authorization", "Bearer owner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.request.status").value("COLLECTING"));
        verify(maintenanceRequestUseCase).submit(1L, 11L);
        mvc.perform(post("/v1/maintenance-requests/11/close").header("Authorization", "Bearer owner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.request.status").value("CLOSED"));
        verify(maintenanceRequestUseCase).close(1L, 11L);
    }

    @Test
    void comparisonExposesPricesAndKeepsOperatorFieldsOutsideThePublicShape() throws Exception {
        MaintenanceQuoteDetail quote = MaintenanceQuoteDetail.of(
                41L,
                11L,
                31L,
                "청소업체",
                ExternalMaintenanceQuoteStatus.RECEIVED,
                ExternalMaintenanceQuoteType.RANGE,
                100_000L,
                150_000L,
                true,
                null,
                null,
                false,
                10_000L,
                20_000L,
                110_000L,
                170_000L,
                List.of(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0,
                null);
        MaintenanceComparisonResponse comparison = new MaintenanceComparisonResponse(
                11L,
                ExternalMaintenanceRequestStatus.COLLECTING,
                null,
                MaintenanceCounts.of(1, 1, 1, 0, 0, 0, 0, 0, 0),
                List.of(quote),
                null,
                null,
                null);
        given(maintenanceRequestUseCase.comparison(1L, 11L)).willReturn(comparison);
        given(maintenanceRequestUseCase.quote(2L, 41L))
                .willThrow(BusinessException.of(ErrorCode.MAINTENANCE_FORBIDDEN));
        String response = mvc.perform(get("/v1/maintenance-requests/11/quotes").header("Authorization", "Bearer owner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.pricedQuoteCount").value(1))
                .andExpect(jsonPath("$.quotes[0].totalMinAmount").value(110000))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(response).doesNotContain("operatorNote", "recordedByUserId", "sentByUserId", "vendorPhone");
        mvc.perform(get("/v1/maintenance-quotes/41").header("Authorization", "Bearer other"))
                .andExpect(status().isForbidden());
    }

    private MaintenanceRequestDetail detail(ExternalMaintenanceRequestStatus status) {
        MaintenanceRequestInfo request = MaintenanceRequestInfo.of(
                11L,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                status,
                null,
                null,
                null,
                null,
                null,
                LocalDateTime.of(2026, 9, 30, 9, 0),
                null,
                null,
                null);
        return new MaintenanceRequestDetail(
                request, MaintenanceCounts.of(0, 0, 0, 0, 0, 0, 0, 0, 0), List.of(), List.of());
    }
}

package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.admin.application.AdminMaintenanceQueryService;
import com.landy.admin.domain.vo.MaintenanceProcessingUpdate;
import com.landy.admin.domain.vo.MaintenanceQuoteCorrectionData;
import com.landy.admin.domain.vo.MaintenanceQuoteResponse;
import com.landy.admin.global.auth.AdminRequestAttributes;
import com.landy.admin.global.auth.AdminUserIdArgumentResolver;
import com.landy.admin.global.exception.AdminExceptionHandler;
import com.landy.admin.implementation.AdminMaintenanceProcessingUpdater;
import com.landy.admin.implementation.AdminMaintenanceQuoteCorrectionRecorder;
import com.landy.admin.implementation.AdminMaintenanceQuoteRecorder;

/** 요청 변환 때 수행하던 집수리 값 검증·정규화가 관리자 기록 작업 호출 전에 유지되는지 검사한다. */
class AdminMaintenanceCommandBoundaryTest {

    private final AdminMaintenanceQueryService adminMaintenanceQueryService = mock(AdminMaintenanceQueryService.class);
    private final AdminMaintenanceQuoteRecorder maintenanceQuoteRecorder = mock(AdminMaintenanceQuoteRecorder.class);
    private final AdminMaintenanceQuoteCorrectionRecorder maintenanceQuoteCorrectionRecorder =
            mock(AdminMaintenanceQuoteCorrectionRecorder.class);
    private final AdminMaintenanceProcessingUpdater maintenanceProcessingUpdater =
            mock(AdminMaintenanceProcessingUpdater.class);
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new AdminMaintenanceController(
                        adminMaintenanceQueryService,
                        maintenanceQuoteRecorder,
                        maintenanceQuoteCorrectionRecorder,
                        maintenanceProcessingUpdater))
                .setCustomArgumentResolvers(new AdminUserIdArgumentResolver())
                // 관리자 오류와 요청 형식 오류를 모두 관리자 처리기가 변환한다.
                .setControllerAdvice(new AdminExceptionHandler(false))
                .build();
    }

    @Test
    void processingNormalizesReasonAndTimestampBeforePassingCommand() throws Exception {
        mvc.perform(patch("/v1/admin/maintenance-requests/17/processing")
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 9L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status":"DELAYED","reason":"  일정 조정  ",
                                 "closesAt":"2026-10-01T12:00:00.123456789"}
                                """))
                .andExpect(status().isOk());
        ArgumentCaptor<MaintenanceProcessingUpdate> command =
                ArgumentCaptor.forClass(MaintenanceProcessingUpdate.class);
        verify(maintenanceProcessingUpdater).changeRequest(eq(9L), eq(17L), command.capture());
        assertThat(command.getValue().reason()).isEqualTo("일정 조정");
        assertThat(command.getValue().closesAt()).isEqualTo(LocalDateTime.parse("2026-10-01T12:00:00.123456"));
    }

    @Test
    void quoteResponseKeepsDateNormalizationAndExplicitZeroAndFalse() throws Exception {
        mvc.perform(put("/v1/admin/maintenance-quotes/23/response")
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 9L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(response()))
                .andExpect(status().isOk());
        ArgumentCaptor<MaintenanceQuoteResponse> command = ArgumentCaptor.forClass(MaintenanceQuoteResponse.class);
        verify(maintenanceQuoteRecorder).recordResponse(eq(9L), eq(23L), command.capture());
        MaintenanceQuoteResponse quoteResponse = command.getValue();
        assertThat(quoteResponse.respondedAt()).isEqualTo(LocalDateTime.parse("2026-10-01T12:00:00.123456"));
        assertThat(quoteResponse.availableDates())
                .containsExactly(LocalDate.parse("2026-10-02"), LocalDate.parse("2026-10-03"));
        assertThat(quoteResponse.minAmount()).isZero();
        assertThat(quoteResponse.travelFeeIncluded()).isFalse();
        assertThat(quoteResponse.travelFeeMin()).isZero();
        assertThat(quoteResponse.materialsFeeIncluded()).isNull();
    }

    @Test
    void nestedCorrectionKeepsRevisionReasonAndFullResponse() throws Exception {
        mvc.perform(post("/v1/admin/maintenance-quotes/23/corrections")
                        .requestAttr(AdminRequestAttributes.ADMIN_USER_ID, 9L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRevision\":0,\"reason\":\"  견적 정정  \",\"response\":" + response() + "}"))
                .andExpect(status().isOk());
        ArgumentCaptor<MaintenanceQuoteCorrectionData> command =
                ArgumentCaptor.forClass(MaintenanceQuoteCorrectionData.class);
        verify(maintenanceQuoteCorrectionRecorder).correct(eq(9L), eq(23L), command.capture());
        assertThat(command.getValue().expectedRevision()).isZero();
        assertThat(command.getValue().reason()).isEqualTo("견적 정정");
        assertThat(command.getValue().response().availableDates()).hasSize(2);
        assertThat(command.getValue().response().travelFeeIncluded()).isFalse();
    }

    private String response() {
        return """
                {"status":"RECEIVED","quoteType":"RANGE","respondedAt":"2026-10-01T12:00:00.123456789",
                 "minAmount":0,"maxAmount":10000,"travelFeeIncluded":false,"travelFeeMin":0,"travelFeeMax":0,
                 "availableDates":["2026-10-03","2026-10-02","2026-10-03"]}
                """;
    }
}

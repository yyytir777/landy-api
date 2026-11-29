package com.landy.admin.presentation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.admin.application.AdminAlimtalkService;
import com.landy.admin.application.AdminBatchService;
import com.landy.admin.application.AdminContractDocumentService;
import com.landy.admin.application.AdminNotificationService;
import com.landy.admin.application.dto.AdminAlimtalkListResponse;
import com.landy.admin.application.dto.AdminAlimtalkSearchCriteria;
import com.landy.admin.application.dto.AdminBatchExecutionListResponse;
import com.landy.admin.application.dto.AdminBatchExecutionSearchCriteria;
import com.landy.admin.application.dto.AdminContractDocumentListResponse;
import com.landy.admin.application.dto.AdminContractDocumentSearchCriteria;
import com.landy.admin.application.dto.AdminNotificationListResponse;
import com.landy.admin.application.dto.AdminNotificationSearchCriteria;
import com.landy.admin.application.dto.AdminOutboxListResponse;
import com.landy.admin.application.dto.AdminOutboxSearchCriteria;
import com.landy.admin.application.readmodel.AdminSignupDailyCount;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.global.exception.AdminExceptionHandler;
import com.landy.admin.implementation.AdminOperationalDisplayReader;
import com.landy.admin.implementation.AdminSignupReader;
import com.landy.admin.infra.persistence.AdminOperationalIdentityQueryRepository;
import com.landy.admin.infra.persistence.AdminSignupQueryRepository;
import com.landy.contractocr.application.ContractOcrAnalysisService;

/** 새 선택 조건의 HTTP 파싱과 기존 페이지/기간 입력 연결을 검증한다. SQL 결과는 PostgreSQL 테스트가 맡는다. */
@ExtendWith(MockitoExtension.class)
class AdminOperationalSearchControllerTest {
    @Mock
    private AdminNotificationService notifications;

    @Mock
    private AdminAlimtalkService alimtalks;

    @Mock
    private AdminBatchService batches;

    @Mock
    private AdminContractDocumentService documents;

    @Mock
    private ContractOcrAnalysisService analyses;

    @Mock
    private AdminSignupQueryRepository signups;

    private MockMvc mvc;
    private static final LocalDate DAY = LocalDate.of(2026, 10, 5);

    @BeforeEach
    void setup() {
        AdminOperationalDisplayReader display =
                new AdminOperationalDisplayReader(mock(AdminOperationalIdentityQueryRepository.class));
        PageableHandlerMethodArgumentResolver pages = new PageableHandlerMethodArgumentResolver();
        pages.setOneIndexedParameters(true);
        mvc = MockMvcBuilders.standaloneSetup(
                        new AdminNotificationController(notifications, display),
                        new AdminAlimtalkController(alimtalks, display),
                        new AdminBatchController(batches),
                        new AdminContractDocumentController(documents, analyses, display),
                        new AdminDashboardController(new AdminSignupReader(
                                signups, Clock.fixed(Instant.parse("2026-10-25T03:00:00Z"), ZoneOffset.UTC))))
                .setCustomArgumentResolvers(pages)
                .setControllerAdvice(new AdminExceptionHandler(false))
                .build();
    }

    @Test
    void notificationsBindExactIdsLiteralTitleAndSeparateCreatedAndTargetRanges() throws Exception {
        given(notifications.getNotifications(any(), any(), any(), any(AdminNotificationSearchCriteria.class), any()))
                .willReturn(AdminNotificationListResponse.from(Page.empty()));
        mvc.perform(get("/v1/admin/notifications")
                        .param("notificationId", "77")
                        .param("tenantId", "3")
                        .param("keyword", "50%_!")
                        .param("createdFrom", "2026-10-05")
                        .param("createdTo", "2026-10-05")
                        .param("targetFrom", "2026-09-01")
                        .param("targetTo", "2026-09-30")
                        .param("page", "2")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notifications").isArray());
        verify(notifications)
                .getNotifications(
                        null,
                        null,
                        null,
                        new AdminNotificationSearchCriteria(
                                77L, 3L, "50%_!", DAY, DAY, DAY.minusDays(34), DAY.minusDays(5)),
                        PageRequest.of(1, 1));
    }

    @Test
    void outboxBindsNotificationTokenAndBothTimestampRanges() throws Exception {
        given(notifications.getOutboxes(any(), any(), any(), any(AdminOutboxSearchCriteria.class), any()))
                .willReturn(AdminOutboxListResponse.from(Page.empty()));
        mvc.perform(get("/v1/admin/notifications/outbox")
                        .param("notificationId", "77")
                        .param("fcmTokenId", "9")
                        .param("lastAttemptedFrom", "2026-10-05")
                        .param("lastAttemptedTo", "2026-10-05")
                        .param("sentFrom", "2026-10-05")
                        .param("sentTo", "2026-10-05"))
                .andExpect(status().isOk());
        verify(notifications)
                .getOutboxes(
                        null,
                        null,
                        null,
                        new AdminOutboxSearchCriteria(77L, 9L, DAY, DAY, DAY, DAY),
                        PageRequest.of(0, 20));
    }

    @Test
    void alimtalkKeepsTargetDatesSeparateFromRequestedDates() throws Exception {
        given(alimtalks.getAlimtalks(
                        any(), any(), any(), any(), any(), any(), any(), any(AdminAlimtalkSearchCriteria.class), any()))
                .willReturn(AdminAlimtalkListResponse.from(Page.empty()));
        mvc.perform(get("/v1/admin/alimtalks")
                        .param("alimtalkId", "88")
                        .param("messageId", "provider-9")
                        .param("status", "SENT")
                        .param("from", "2026-09-01")
                        .param("to", "2026-09-30")
                        .param("requestedFrom", "2026-10-05")
                        .param("requestedTo", "2026-10-05"))
                .andExpect(status().isOk());
        verify(alimtalks)
                .getAlimtalks(
                        null,
                        null,
                        null,
                        null,
                        AdminAlimtalkStatus.SENT,
                        DAY.minusDays(34),
                        DAY.minusDays(5),
                        new AdminAlimtalkSearchCriteria(88L, "provider-9", DAY, DAY),
                        PageRequest.of(
                                0,
                                20,
                                org.springframework.data.domain.Sort.by(
                                        org.springframework.data.domain.Sort.Direction.DESC, "createdAt")));
    }

    @Test
    void batchKeepsTargetDatesSeparateFromStartedDates() throws Exception {
        given(batches.getExecutions(
                        any(), any(), any(), any(), any(), any(AdminBatchExecutionSearchCriteria.class), any()))
                .willReturn(AdminBatchExecutionListResponse.from(Page.empty()));
        mvc.perform(get("/v1/admin/batch/executions")
                        .param("executionId", "99")
                        .param("targetDateFrom", "2026-09-01")
                        .param("targetDateTo", "2026-09-30")
                        .param("startedFrom", "2026-10-05")
                        .param("startedTo", "2026-10-05"))
                .andExpect(status().isOk());
        verify(batches)
                .getExecutions(
                        null,
                        null,
                        null,
                        DAY.minusDays(34),
                        DAY.minusDays(5),
                        new AdminBatchExecutionSearchCriteria(99L, DAY, DAY),
                        PageRequest.of(0, 20));
    }

    @Test
    void documentsKeepZeroBasedPagingUploadScopeAndPublicRejectedVocabulary() throws Exception {
        UUID uploadId = UUID.randomUUID();
        given(documents.list(
                        any(), any(), any(AdminContractDocumentSearchCriteria.class), any(int.class), any(int.class)))
                .willReturn(new AdminContractDocumentListResponse(List.of(), 1, 1, 0));
        mvc.perform(get("/v1/admin/contract-documents")
                        .param("status", "COMPLETED")
                        .param("uploadId", uploadId.toString())
                        .param("userId", "1")
                        .param("propertyId", "2")
                        .param("tenantId", "3")
                        .param("documentStatus", "REJECTED")
                        .param("createdFrom", "2026-10-05")
                        .param("createdTo", "2026-10-05")
                        .param("updatedFrom", "2026-10-05")
                        .param("updatedTo", "2026-10-05")
                        .param("page", "1")
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1));
        verify(documents)
                .list(
                        "COMPLETED",
                        uploadId,
                        new AdminContractDocumentSearchCriteria(1L, 2L, 3L, "REJECTED", DAY, DAY, DAY, DAY),
                        1,
                        1);
    }

    @Test
    void malformedDatesAndStoredDecisionVocabularyAreRejectedBeforeQuery() throws Exception {
        mvc.perform(get("/v1/admin/notifications").param("createdFrom", "2026-02-30"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/admin/contract-documents").param("documentStatus", "DISCARDED"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(notifications, documents);
    }

    @Test
    void signupDashboardDefaultsToSevenKoreanCalendarDaysAndSerializesTheAdminChartContract() throws Exception {
        given(signups.findDailyCounts(any(), any()))
                .willReturn(List.of(
                        new AdminSignupDailyCount(LocalDate.of(2026, 10, 19), 2),
                        new AdminSignupDailyCount(LocalDate.of(2026, 10, 25), 7)));

        mvc.perform(get("/v1/admin/dashboard/signups"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.startDate").value("2026-10-19"))
                .andExpect(jsonPath("$.endDate").value("2026-10-25"))
                .andExpect(jsonPath("$.timezone").value("Asia/Seoul"))
                .andExpect(jsonPath("$.totalCount").value(9))
                .andExpect(jsonPath("$.dailyCounts.length()").value(7))
                .andExpect(jsonPath("$.dailyCounts[0].date").value("2026-10-19"))
                .andExpect(jsonPath("$.dailyCounts[0].count").value(2))
                .andExpect(jsonPath("$.dailyCounts[1].count").value(0))
                .andExpect(jsonPath("$.dailyCounts[6].date").value("2026-10-25"))
                .andExpect(jsonPath("$.dailyCounts[6].count").value(7))
                .andExpect(jsonPath("$.generatedAt").value("2026-10-25T12:00:00+09:00"));

        verify(signups)
                .findDailyCounts(
                        LocalDate.of(2026, 10, 19).atStartOfDay(),
                        LocalDate.of(2026, 10, 26).atStartOfDay());
    }

    @ParameterizedTest
    @CsvSource(
            value = {
                "2026-10-19,NULL",
                "NULL,2026-10-25",
                "'',2026-10-25",
                "2026-10-19,''",
                "'',''",
                "2026-2-01,2026-02-07",
                "2026-02-30,2026-03-06"
            },
            nullValues = "NULL")
    void signupDashboardRejectsIncompleteOrMalformedHttpDates(String startDate, String endDate) throws Exception {
        MockHttpServletRequestBuilder request = get("/v1/admin/dashboard/signups");
        if (startDate != null) request.param("startDate", startDate);
        if (endDate != null) request.param("endDate", endDate);

        mvc.perform(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/query-param-invalid"));
        verifyNoInteractions(signups);
    }
}

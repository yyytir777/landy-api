package com.landy.apis.global.presentation.paging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.apis.notification.presentation.NotificationController;
import com.landy.apis.rental.expense.presentation.ExpenseController;
import com.landy.apis.rental.payment.presentation.PaymentController;
import com.landy.apis.rental.room.presentation.RoomMemoController;
import com.landy.apis.rental.tenant.presentation.TenantController;
import com.landy.apis.sms.presentation.SmsHistoryController;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.notification.application.NotificationUseCase;
import com.landy.usecases.notification.application.dto.NotificationListResponse;
import com.landy.usecases.rental.expense.application.ExpenseUseCase;
import com.landy.usecases.rental.expense.application.dto.ExpenseListResponse;
import com.landy.usecases.rental.payment.application.PaymentUseCase;
import com.landy.usecases.rental.payment.application.dto.PaymentListResponse;
import com.landy.usecases.rental.room.application.RoomMemoUseCase;
import com.landy.usecases.rental.room.application.dto.RoomMemoListResponse;
import com.landy.usecases.rental.tenant.application.TenantBillingQueryUseCase;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingListResponse;
import com.landy.usecases.sms.application.SmsHistoryUseCase;
import com.landy.usecases.sms.application.dto.SmsHistoryListResponse;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

/** 실제 HTTP 진입점이 기본값과 호환 입력을 해석해 순수 application 조회 계약으로 넘기는지 검사한다. */
@ExtendWith(MockitoExtension.class)
class ApiPaginationControllerRegressionTest {

    private static final Long USER_ID = 77L;
    private static final Long RESOURCE_ID = 10L;
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 29);

    @Mock
    private NotificationUseCase notificationUseCase;

    @Mock
    private PaymentUseCase paymentUseCase;

    @Mock
    private RoomMemoUseCase roomMemoUseCase;

    @Mock
    private TenantBillingQueryUseCase tenantBillingQueryUseCase;

    @Mock
    private SmsHistoryUseCase smsHistoryUseCase;

    @Mock
    private ExpenseUseCase expenseUseCase;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(
                        new NotificationController(notificationUseCase),
                        new PaymentController(paymentUseCase),
                        new RoomMemoController(roomMemoUseCase),
                        new TenantController(mock(TenantUseCase.class), tenantBillingQueryUseCase),
                        new SmsHistoryController(smsHistoryUseCase),
                        new ExpenseController(expenseUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver(), new PaginationArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .build();
    }

    @ParameterizedTest
    @EnumSource(ListEndpoint.class)
    void omittedPaginationPreservesEachEndpointsDefault(ListEndpoint endpoint) throws Exception {
        stubEmptyResponse(endpoint);

        mvc.perform(request(endpoint))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        assertThat(capturedQueries(endpoint, 1)).containsExactly(new PageQuery(0, endpoint.defaultSize));
    }

    @ParameterizedTest
    @ValueSource(strings = {"page", "size"})
    void expenseRejectsDuplicatePaginationBeforeCallingTheApplication(String parameter) throws Exception {
        mvc.perform(request(ListEndpoint.EXPENSES).queryParam(parameter, "1", "2"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        verifyNoInteractions(expenseUseCase);
    }

    @ParameterizedTest
    @ValueSource(strings = {"page", "size"})
    void expenseRejectsEmptyPaginationBeforeCallingTheApplication(String parameter) throws Exception {
        mvc.perform(request(ListEndpoint.EXPENSES).queryParam(parameter, ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        verifyNoInteractions(expenseUseCase);
    }

    private MockHttpServletRequestBuilder request(ListEndpoint endpoint) {
        return get(endpoint.path).requestAttr(AuthInterceptor.USER_ID, USER_ID);
    }

    private void stubEmptyResponse(ListEndpoint endpoint) {
        int size = endpoint.defaultSize;
        switch (endpoint) {
            case NOTIFICATIONS ->
                given(notificationUseCase.getNotifications(eq(USER_ID), any(PageQuery.class)))
                        .willReturn(new NotificationListResponse(List.of(), 1, size, false));
            case PAYMENTS ->
                given(paymentUseCase.getPayments(eq(USER_ID), isNull(), isNull(), isNull(), any(PageQuery.class)))
                        .willReturn(new PaymentListResponse(List.of(), 1, size, false));
            case ROOM_MEMOS ->
                given(roomMemoUseCase.getMemos(eq(USER_ID), eq(RESOURCE_ID), any(PageQuery.class)))
                        .willReturn(new RoomMemoListResponse(List.of(), 1, size, false));
            case TENANT_BILLINGS ->
                given(tenantBillingQueryUseCase.getBillings(
                                eq(USER_ID), eq(RESOURCE_ID), any(PageQuery.class), eq(false)))
                        .willReturn(new TenantBillingListResponse(
                                RESOURCE_ID,
                                LocalDateTime.of(TODAY, java.time.LocalTime.NOON),
                                List.of(),
                                1,
                                size,
                                false));
            case SMS_HISTORIES ->
                given(smsHistoryUseCase.getHistories(eq(USER_ID), any(PageQuery.class)))
                        .willReturn(new SmsHistoryListResponse(List.of(), 1, size, false));
            case EXPENSES ->
                given(expenseUseCase.getExpenses(
                                eq(USER_ID),
                                isNull(),
                                isNull(),
                                isNull(),
                                isNull(),
                                isNull(),
                                isNull(),
                                any(PageQuery.class)))
                        .willReturn(
                                new ExpenseListResponse(TODAY, TODAY, TODAY, null, null, List.of(), 1, size, false));
        }
    }

    private List<PageQuery> capturedQueries(ListEndpoint endpoint, int calls) {
        ArgumentCaptor<PageQuery> query = ArgumentCaptor.forClass(PageQuery.class);
        switch (endpoint) {
            case NOTIFICATIONS ->
                verify(notificationUseCase, times(calls)).getNotifications(eq(USER_ID), query.capture());
            case PAYMENTS ->
                verify(paymentUseCase, times(calls))
                        .getPayments(eq(USER_ID), isNull(), isNull(), isNull(), query.capture());
            case ROOM_MEMOS ->
                verify(roomMemoUseCase, times(calls)).getMemos(eq(USER_ID), eq(RESOURCE_ID), query.capture());
            case TENANT_BILLINGS ->
                verify(tenantBillingQueryUseCase, times(calls))
                        .getBillings(eq(USER_ID), eq(RESOURCE_ID), query.capture(), eq(false));
            case SMS_HISTORIES -> verify(smsHistoryUseCase, times(calls)).getHistories(eq(USER_ID), query.capture());
            case EXPENSES ->
                verify(expenseUseCase, times(calls))
                        .getExpenses(
                                eq(USER_ID),
                                isNull(),
                                isNull(),
                                isNull(),
                                isNull(),
                                isNull(),
                                isNull(),
                                query.capture());
        }
        return query.getAllValues();
    }

    private enum ListEndpoint {
        NOTIFICATIONS("/v1/notifications", 10),
        PAYMENTS("/v1/payments", 10),
        ROOM_MEMOS("/v1/rooms/10/memos", 10),
        TENANT_BILLINGS("/v1/tenants/10/billings", 10),
        SMS_HISTORIES("/v1/sms-histories", 10),
        EXPENSES("/v1/expenses", 20);

        private final String path;
        private final int defaultSize;

        ListEndpoint(String path, int defaultSize) {
            this.path = path;
            this.defaultSize = defaultSize;
        }
    }
}

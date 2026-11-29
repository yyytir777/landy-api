package com.landy.apis.rental.payment.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.rental.payment.application.PaymentUseCase;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsCommand;
import com.landy.usecases.rental.payment.application.dto.CreatePaymentsResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentListResponse;
import com.landy.usecases.rental.payment.application.dto.PaymentResponse;
import com.landy.usecases.rental.payment.application.dto.UpdatePaymentCommand;
import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;
import com.landy.web.global.presentation.paging.PaginationArgumentResolver;

@ExtendWith(MockitoExtension.class)
class PaymentControllerTest {

    @Mock
    private PaymentUseCase paymentUseCase;

    @Mock
    private AuthUseCase authUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        // 인증 자체는 별도 검증한다. 여기서는 실제 HTTP 인터셉터와 공개 인증 계약으로 요청자 ID 전달을 검증한다.
        lenient().when(authUseCase.authenticate("access", false)).thenReturn(1L);
        PaginationArgumentResolver pageableResolver = new PaginationArgumentResolver();
        mockMvc = MockMvcBuilders.standaloneSetup(new PaymentController(paymentUseCase))
                .setCustomArgumentResolvers(new AuthArgumentResolver(), pageableResolver)
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addInterceptors(new AuthInterceptor(authUseCase))
                .build();
    }

    @Test
    void getPaymentsKeepsOriginalPaymentListWithoutBillingReadModelFields() throws Exception {
        given(paymentUseCase.getPayments(eq(1L), eq(10L), isNull(), isNull(), any()))
                .willReturn(
                        new PaymentListResponse(List.of(paymentResponse(100L, YearMonth.of(2026, 5))), 1, 10, false));

        mockMvc.perform(get("/v1/payments")
                        .queryParam("tenantId", "10")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].paymentId").value(100))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.billings").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.calculatedAt").doesNotHaveJsonPath());
    }

    @Test
    void createPaymentReturnsCreatedWithTheRecordedPayment() throws Exception {
        PaymentResponse response = new PaymentResponse(
                100L,
                10L,
                YearMonth.of(2026, 11),
                LocalDate.of(2026, 10, 27),
                500_000L,
                500_000L,
                0L,
                ExternalPaymentSource.MANUAL,
                LocalDateTime.of(2026, 10, 27, 12, 0));
        given(paymentUseCase.createPayment(eq(1L), any())).willReturn(response);

        mockMvc.perform(post("/v1/payments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": 10,
                                  "billingMonth": "2026-11",
                                  "paidAt": "2026-10-27",
                                  "amount": 500000,
                                  "paymentSource": "MANUAL"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentId").value(100))
                .andExpect(jsonPath("$.billingMonth").value("2026-11"))
                .andExpect(jsonPath("$.paidAt").value("2026-10-27"))
                .andExpect(jsonPath("$.amount").value(500000));
    }

    @Test
    void createPaymentsAcceptsRequestWrapperAndReturnsItemsWrapper() throws Exception {
        given(paymentUseCase.createPayments(any(), any()))
                .willReturn(new CreatePaymentsResponse(List.of(
                        paymentResponse(100L, YearMonth.of(2026, 5)), paymentResponse(101L, YearMonth.of(2026, 4)))));

        mockMvc.perform(post("/v1/payments/batch")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "payments": [
                                    {
                                      "tenantId": 10,
                                      "billingMonth": "2026-05",
                                      "paidAt": "2026-05-05",
                                      "amount": 500000,
                                      "paymentSource": "MANUAL"
                                    },
                                    {
                                      "tenantId": 10,
                                      "billingMonth": "2026-04",
                                      "paidAt": "2026-04-05",
                                      "amount": 500000,
                                      "paymentSource": "BANK_AUTO"
                                    }
                                  ]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].paymentId").value(100L))
                .andExpect(jsonPath("$.items[1].paymentId").value(101L));

        ArgumentCaptor<CreatePaymentsCommand> requestCaptor = ArgumentCaptor.forClass(CreatePaymentsCommand.class);
        verify(paymentUseCase).createPayments(eq(1L), requestCaptor.capture());
        assertThat(requestCaptor.getValue().payments())
                .extracting(request -> request.billingMonth())
                .containsExactly(YearMonth.of(2026, 5), YearMonth.of(2026, 4));
    }

    @Test
    void updatePaymentPreservesOmittedFieldsAndExplicitZeroAllocationInCommand() throws Exception {
        given(paymentUseCase.updatePayment(eq(1L), eq(100L), any()))
                .willReturn(paymentResponse(100L, YearMonth.of(2026, 5)));

        mockMvc.perform(patch("/v1/payments/100")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"rentAmount": 0, "maintenanceAmount": 500000}
                                """))
                .andExpect(status().isOk());

        var captor = ArgumentCaptor.forClass(UpdatePaymentCommand.class);
        verify(paymentUseCase).updatePayment(eq(1L), eq(100L), captor.capture());
        UpdatePaymentCommand command = captor.getValue();
        assertThat(command.billingMonth()).isNull();
        assertThat(command.paidAt()).isNull();
        assertThat(command.amount()).isNull();
        assertThat(command.paymentSource()).isNull();
        assertThat(command.rentAmount()).isZero();
        assertThat(command.maintenanceAmount()).isEqualTo(500_000L);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBatchBodies")
    void createPaymentsRejectsInvalidBatchBody(String caseName, String body) throws Exception {
        mockMvc.perform(post("/v1/payments/batch")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/request-body-invalid"));

        verify(paymentUseCase, never()).createPayments(any(), any());
    }

    static Stream<Arguments> invalidBatchBodies() {
        return Stream.of(
                Arguments.of("empty payments", "{\"payments\": []}"),
                Arguments.of("null payment element", "{\"payments\": [null]}"),
                Arguments.of("nested amount zero", """
                        {
                          "payments": [
                            {
                              "tenantId": 10,
                              "billingMonth": "2026-05",
                              "paidAt": "2026-05-05",
                              "amount": 0,
                              "paymentSource": "MANUAL"
                            }
                          ]
                        }
                        """),
                Arguments.of("missing payments", "{}"),
                Arguments.of("nested billingMonth missing", """
                        {
                          "payments": [
                            {
                              "tenantId": 10,
                              "paidAt": "2026-05-05",
                              "amount": 500000,
                              "paymentSource": "MANUAL"
                            }
                          ]
                        }
                        """),
                Arguments.of(
                        "more than 100 payments",
                        IntStream.range(0, 101)
                                .mapToObj(ignored -> validPaymentJson())
                                .collect(Collectors.joining(",", "{\"payments\":[", "]}"))),
                Arguments.of("legacy raw list body", "[]"));
    }

    @Test
    void createPaymentsAcceptsExactlyOneHundredPayments() throws Exception {
        String content = IntStream.range(0, 100)
                .mapToObj(ignored -> validPaymentJson())
                .collect(Collectors.joining(",", "{\"payments\":[", "]}"));
        given(paymentUseCase.createPayments(any(), any())).willReturn(new CreatePaymentsResponse(List.of()));

        mockMvc.perform(post("/v1/payments/batch")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(content))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.items").isArray());
    }

    private static String validPaymentJson() {
        return """
                {
                  "tenantId": 10,
                  "billingMonth": "2026-05",
                  "paidAt": "2026-05-05",
                  "amount": 500000,
                  "paymentSource": "MANUAL"
                }
                """;
    }

    private PaymentResponse paymentResponse(Long paymentId, YearMonth billingMonth) {
        return new PaymentResponse(
                paymentId,
                10L,
                billingMonth,
                billingMonth.atDay(5),
                500_000L,
                500_000L,
                0L,
                ExternalPaymentSource.MANUAL,
                LocalDateTime.of(LocalDate.of(2026, 5, 5), LocalTime.NOON));
    }
}

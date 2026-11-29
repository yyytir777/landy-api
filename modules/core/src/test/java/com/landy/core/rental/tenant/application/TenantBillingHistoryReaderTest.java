package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.PaymentFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.payment.domain.entity.Payment;
import com.landy.core.rental.payment.domain.type.PaymentSource;
import com.landy.core.rental.payment.infra.persistence.PaymentRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.implementation.TenantBillingHistoryReader;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.payment.application.type.ExternalPaymentSource;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantBillingRow;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

@ExtendWith(MockitoExtension.class)
class TenantBillingHistoryReaderTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final PageQuery FIRST_PAGE = new PageQuery(0, 10);

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantBillingPolicyRepository billingPolicyRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Test
    @DisplayName("7월과 9월 납부 사이에 기록이 없는 8월을 채우고 조회당 원장을 한 번씩만 읽는다")
    void includesMissingMonthWithoutCreatingPaymentsOrPerMonthQueries() {
        givenAccount(
                tenant("2026-07-01", null),
                List.of(),
                payment(1L, "2026-07", 110_000L),
                payment(2L, "2026-09", 110_000L));

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-09-08").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.tenantId()).isEqualTo(10L);
        assertThat(response.calculatedAt()).isEqualTo(LocalDateTime.of(2026, 9, 8, 12, 0));
        assertThat(response.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2026-09"), month("2026-08"), month("2026-07"));
        assertThat(response.items().get(1).payment()).isNull();
        assertThat(response.items().get(1).billing()).satisfies(billing -> {
            assertThat(billing.totalMonthlyCharge()).isEqualTo(110_000L);
            assertThat(billing.paidAmount()).isZero();
            assertThat(billing.remainingAmount()).isEqualTo(110_000L);
            assertThat(billing.status()).isEqualTo(ExternalTenantCollectionStatus.OVERDUE);
        });
        assertThat(response.items().getFirst().payment().paymentId()).isEqualTo(2L);
        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(10);
        assertThat(response.hasNext()).isFalse();
        verify(tenantRepository).findByTenantIdAndDeletedAtIsNull(10L);
        verify(billingPolicyRepository).findAllByTenantIdInAndDeletedAtIsNull(List.of(10L));
        verify(paymentRepository).findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(10L));
        verifyNoMoreInteractions(tenantRepository, billingPolicyRepository, paymentRepository);
    }

    @Test
    @DisplayName("서울 자정에 달이 바뀌면 납부일을 기다리지 않고 새 귀속월을 표시한다")
    void opensNewMonthAtSeoulMidnight() {
        givenAccount(tenant("2026-08-01", null), List.of());

        TenantBillingListResponse august = readerAt("2026-08-31T14:59:59Z").getBillings(1L, 10L, FIRST_PAGE, false);
        TenantBillingListResponse september = readerAt("2026-08-31T15:00:00Z").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(august.items()).extracting(TenantBillingRow::billingMonth).containsExactly(month("2026-08"));
        assertThat(september.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2026-09"), month("2026-08"));
        assertThat(september.calculatedAt()).isEqualTo(LocalDateTime.of(2026, 9, 1, 0, 0));
        assertThat(september.items().getFirst().billing().status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
    }

    @ParameterizedTest
    @CsvSource({"2026-09-05,SCHEDULED", "2026-09-06,UNPAID"})
    @DisplayName("현재 귀속월 행은 요청 시각의 서울 날짜로 판정해 납부일 당일은 예정, 다음 날은 미납이다")
    void judgesCurrentMonthRowByRequestDate(String today, ExternalTenantCollectionStatus expected) {
        givenAccount(tenant("2026-09-01", null), List.of());

        TenantBillingListResponse response = tenantBillingHistoryReader(today).getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.items())
                .singleElement()
                .satisfies(row -> assertThat(row.billing().status()).isEqualTo(expected));
    }

    @Test
    @DisplayName("과거 회차는 당시 월세 관리비 납부일 정책으로 계산한다")
    void usesHistoricalPolicyInsteadOfLatestTenantSettings() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 7, 1))
                .rentPrice(150_000L)
                .maintenanceFee(20_000L)
                .paymentDay(10)
                .build();
        givenAccount(
                tenant,
                List.of(policy("2026-07", 100_000L, 10_000L, 5), policy("2026-09", 150_000L, 20_000L, 10)),
                payment(1L, "2026-08", 110_000L));

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-09-08").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.items().getFirst().billing()).satisfies(billing -> {
            assertThat(billing.rentAmount()).isEqualTo(150_000L);
            assertThat(billing.maintenanceFee()).isEqualTo(20_000L);
            assertThat(billing.paymentDueDate()).isEqualTo(LocalDate.of(2026, 9, 10));
        });
        assertThat(response.items().get(1).billing()).satisfies(billing -> {
            assertThat(billing.totalMonthlyCharge()).isEqualTo(110_000L);
            assertThat(billing.paymentDueDate()).isEqualTo(LocalDate.of(2026, 8, 5));
            assertThat(billing.status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        });
    }

    @Test
    @DisplayName("월세의 시작월 종료월은 계약과 겹치는 달이 아니라 청구 기준일로 판정한다")
    void respectsMonthlyContractReferenceDateBoundaries() {
        givenAccount(tenant("2026-07-20", "2026-09-04"), List.of());

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-09-08").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.items()).extracting(TenantBillingRow::billingMonth).containsExactly(month("2026-08"));
    }

    @Test
    @DisplayName("계약이 종료되어도 마지막 후불 귀속월과 다음 달 납부 예정일을 보존한다")
    void preservesFinalPostpaidMonthAfterContractEndAndClampsDay31() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 9, 1))
                .endDate(LocalDate.of(2026, 9, 30))
                .rentPrice(110_000L)
                .paymentDay(31)
                .billingTiming(BillingTiming.POSTPAID)
                .build();
        givenAccount(tenant, List.of());

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-10-01").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.items()).singleElement().satisfies(row -> {
            assertThat(row.billingMonth()).isEqualTo(month("2026-09"));
            assertThat(row.billing().paymentDueDate()).isEqualTo(LocalDate.of(2026, 10, 31));
            assertThat(row.billing().status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
        });
    }

    @Test
    @DisplayName("올인클루시브 연세는 앵커월만 만들되 청구가 없어진 종료월 실제 납부는 보존한다")
    void skipsYearlyNonAnchorMonthsButPreservesPaymentOnlyMonth() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 3, 20))
                .endDate(LocalDate.of(2027, 3, 19))
                .rentPrice(1_200_000L)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .build();
        givenAccount(tenant, List.of(), payment(1L, "2027-03", 100_000L));

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2027-04-01").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2027-03"), month("2026-03"));
        assertThat(response.items().getFirst().billing()).isNull();
        assertThat(response.items().getFirst().payment().amount()).isEqualTo(100_000L);
        assertThat(response.items().get(1).billing().paymentDueDate()).isEqualTo(LocalDate.of(2026, 3, 20));
    }

    @Test
    @DisplayName("연세의 비앵커월에도 별도 관리비가 있으면 관리비 회차를 표시한다")
    void includesMonthlyMaintenanceForYearlyContract() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 3, 20))
                .rentPrice(1_200_000L)
                .maintenanceFee(10_000L)
                .paymentDay(5)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .build();
        givenAccount(tenant, List.of());

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-04-01").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.items()).hasSize(2);
        assertThat(response.items().getFirst().billing()).satisfies(billing -> {
            assertThat(billing.rentAmount()).isZero();
            assertThat(billing.totalMonthlyCharge()).isEqualTo(10_000L);
        });
        assertThat(response.items().get(1).billing().totalMonthlyCharge()).isEqualTo(1_210_000L);
    }

    @Test
    @DisplayName("0원 월세 회차는 만들지 않고 해당 월의 실제 납부만 유지한다")
    void omitsZeroChargeRowsUnlessPaymentExists() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 7, 1))
                .rentPrice(0L)
                .maintenanceFee(0L)
                .build();
        givenAccount(tenant, List.of(), payment(1L, "2026-08", 10_000L));

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-09-08").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.items()).singleElement().satisfies(row -> {
            assertThat(row.billingMonth()).isEqualTo(month("2026-08"));
            assertThat(row.billing()).isNull();
            assertThat(row.payment().paymentId()).isEqualTo(1L);
        });
    }

    @Test
    @DisplayName("청구가 없는 월의 0원 초기 납부는 생략하고 양수 납부 이력만 보존한다")
    void omitsZeroChargeMonthsWithOnlyLegacyZeroPayments() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 7, 1))
                .rentPrice(0L)
                .maintenanceFee(0L)
                .build();
        givenAccount(
                tenant,
                List.of(),
                payment(1L, "2026-07", 10_000L),
                initializedZeroPayment(2L, "2026-08"),
                initializedZeroPayment(3L, "2026-10"));

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-09-08").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.items()).singleElement().satisfies(row -> {
            assertThat(row.billingMonth()).isEqualTo(month("2026-07"));
            assertThat(row.billing()).isNull();
            assertThat(row.payment().amount()).isEqualTo(10_000L);
        });
    }

    @Test
    @DisplayName("0원 납부는 도래한 양수 청구에 남기지만 미래 청구 행을 미리 만들지 않는다")
    void keepsLegacyZeroPaymentOnElapsedBillingButDoesNotOpenFutureMonth() {
        givenAccount(
                tenant("2026-08-01", null),
                List.of(),
                initializedZeroPayment(1L, "2026-08"),
                initializedZeroPayment(2L, "2026-10"));

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-09-08").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2026-09"), month("2026-08"));
        assertThat(response.items().get(1)).satisfies(row -> {
            assertThat(row.payment().paymentId()).isEqualTo(1L);
            assertThat(row.payment().paymentSource()).isEqualTo(ExternalPaymentSource.INITIALIZED);
            assertThat(row.payment().amount()).isZero();
            assertThat(row.billing().totalMonthlyCharge()).isEqualTo(110_000L);
            assertThat(row.billing().paidAmount()).isZero();
            assertThat(row.billing().remainingAmount()).isEqualTo(110_000L);
        });
    }

    @Test
    @DisplayName("미래 계약의 납부 없는 회차를 미리 만들지 않는다")
    void doesNotGenerateFutureContractRows() {
        givenAccount(tenant("2026-10-01", null), List.of());

        assertThat(tenantBillingHistoryReader("2026-09-08")
                        .getBillings(1L, 10L, FIRST_PAGE, false)
                        .items())
                .isEmpty();
    }

    @Test
    @DisplayName("미래 실제 선납은 보존하면서 다른 미래 회차는 생성하지 않는다")
    void preservesFuturePaymentWithItsBillingWithoutGeneratingOtherFutureRows() {
        givenAccount(tenant("2026-09-01", null), List.of(), payment(1L, "2026-11", 110_000L));

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-09-08").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2026-11"), month("2026-09"));
        assertThat(response.items().getFirst().billing().status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
        assertThat(response.items().getFirst().payment().paymentId()).isEqualTo(1L);
    }

    @Test
    @DisplayName("부분 납부의 잔액과 초과 납부의 원장 금액을 구분하고 초기 납부도 완납으로 유지한다")
    void preservesRawPaymentAndCapsOnlyAppliedAmount() {
        Payment initialized = PaymentFixture.builder()
                .paymentId(1L)
                .billingMonth(month("2026-07").atDay(1))
                .amount(110_000L)
                .paymentSource(PaymentSource.INITIALIZED)
                .build();
        givenAccount(
                tenant("2026-07-01", null),
                List.of(),
                initialized,
                payment(2L, "2026-08", 30_000L),
                payment(3L, "2026-09", 150_000L));

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-09-08").getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(response.items().getFirst().payment().amount()).isEqualTo(150_000L);
        assertThat(response.items().getFirst().billing().paidAmount()).isEqualTo(110_000L);
        assertThat(response.items().getFirst().billing().remainingAmount()).isZero();
        assertThat(response.items().get(1).billing().paidAmount()).isEqualTo(30_000L);
        assertThat(response.items().get(1).billing().remainingAmount()).isEqualTo(80_000L);
        assertThat(response.items().get(2).payment().paymentSource()).isEqualTo(ExternalPaymentSource.INITIALIZED);
        assertThat(response.items().get(2).billing().status()).isEqualTo(ExternalTenantCollectionStatus.PAID);
    }

    @Test
    @DisplayName("납부 삭제 후 회차는 미납으로 남고 새 납부가 저장되면 새 ID로 다시 연결한다")
    void keepsRowAcrossPaymentDeletionAndRecreation() {
        givenAccount(tenant("2026-09-01", null), List.of());
        given(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(10L)))
                .willReturn(
                        List.of(payment(1L, "2026-09", 110_000L)),
                        List.of(),
                        List.of(payment(2L, "2026-09", 110_000L)));
        TenantBillingHistoryReader tenantBillingHistoryReader = tenantBillingHistoryReader("2026-09-08");

        TenantBillingRow beforeDelete = tenantBillingHistoryReader
                .getBillings(1L, 10L, FIRST_PAGE, false)
                .items()
                .getFirst();

        TenantBillingRow afterDelete = tenantBillingHistoryReader
                .getBillings(1L, 10L, FIRST_PAGE, false)
                .items()
                .getFirst();

        TenantBillingRow afterRecreate = tenantBillingHistoryReader
                .getBillings(1L, 10L, FIRST_PAGE, false)
                .items()
                .getFirst();

        assertThat(beforeDelete.payment().paymentId()).isEqualTo(1L);
        assertThat(afterDelete.billingMonth()).isEqualTo(beforeDelete.billingMonth());
        assertThat(afterDelete.payment()).isNull();
        assertThat(afterDelete.billing().remainingAmount()).isEqualTo(110_000L);
        assertThat(afterRecreate.payment().paymentId()).isEqualTo(2L);
        assertThat(afterRecreate.billing().remainingAmount()).isZero();
    }

    @Test
    @DisplayName("실제 납부와 청구 회차를 합쳐 최신순 정렬한 뒤 페이지를 나눈다")
    void paginatesAfterUnionInFixedMonthOrder() {
        givenAccount(
                tenant("2026-07-01", null),
                List.of(),
                payment(1L, "2026-11", 110_000L),
                payment(2L, "2026-06", 110_000L));
        TenantBillingHistoryReader tenantBillingHistoryReader = tenantBillingHistoryReader("2026-09-08");

        TenantBillingListResponse first = tenantBillingHistoryReader.getBillings(1L, 10L, new PageQuery(0, 2), false);
        TenantBillingListResponse second = tenantBillingHistoryReader.getBillings(1L, 10L, new PageQuery(1, 2), false);
        TenantBillingListResponse third = tenantBillingHistoryReader.getBillings(1L, 10L, new PageQuery(2, 2), false);
        TenantBillingListResponse beyond = tenantBillingHistoryReader.getBillings(1L, 10L, new PageQuery(3, 2), false);

        assertThat(first.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2026-11"), month("2026-09"));
        assertThat(first.hasNext()).isTrue();
        assertThat(second.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2026-08"), month("2026-07"));
        assertThat(second.page()).isEqualTo(2);
        assertThat(second.hasNext()).isTrue();
        assertThat(third.items()).extracting(TenantBillingRow::billingMonth).containsExactly(month("2026-06"));
        assertThat(third.items().getFirst().billing()).isNull();
        assertThat(third.hasNext()).isFalse();
        assertThat(beyond.items()).isEmpty();
        assertThat(beyond.hasNext()).isFalse();
    }

    @Test
    @DisplayName("페이지 크기를 100으로 제한하고 다음 페이지도 제한된 크기를 기준으로 이어진다")
    void capsPageSizeWithoutSkippingRowsOnFollowingPage() {
        givenAccount(tenant("2016-10-01", null), List.of());
        TenantBillingHistoryReader tenantBillingHistoryReader = tenantBillingHistoryReader("2026-09-08");

        TenantBillingListResponse first = tenantBillingHistoryReader.getBillings(1L, 10L, new PageQuery(0, 500), false);
        TenantBillingListResponse second =
                tenantBillingHistoryReader.getBillings(1L, 10L, new PageQuery(1, 500), false);

        assertThat(first.size()).isEqualTo(100);
        assertThat(first.items()).hasSize(100);
        assertThat(first.hasNext()).isTrue();
        assertThat(second.items()).hasSize(20);
        assertThat(second.items().getFirst().billingMonth())
                .isEqualTo(first.items().getLast().billingMonth().minusMonths(1));
        assertThat(second.items().getLast().billingMonth()).isEqualTo(month("2016-10"));
        assertThat(second.hasNext()).isFalse();
    }

    @Test
    @DisplayName("타인 임차인은 정책이나 납부 원장을 읽기 전에 거부한다")
    void rejectsForeignTenantBeforeLoadingHistory() {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L))
                .willReturn(Optional.of(
                        TenantFixture.builder().tenantId(10L).userId(2L).build()));

        assertThatThrownBy(() -> tenantBillingHistoryReader("2026-09-08").getBillings(1L, 10L, FIRST_PAGE, false))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TENANT_FORBIDDEN));
        verifyNoInteractions(billingPolicyRepository, paymentRepository);
    }

    @Test
    @DisplayName("삭제되었거나 없는 임차인은 조회할 수 없다")
    void rejectsMissingOrDeletedTenant() {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> tenantBillingHistoryReader("2026-09-08").getBillings(1L, 10L, FIRST_PAGE, false))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TENANT_NOT_FOUND));
        verifyNoInteractions(billingPolicyRepository, paymentRepository);
    }

    @Test
    @DisplayName("다음 달 옵션은 다음 유효 귀속월까지만 청구를 추가한다")
    void includesOnlyNextValidBillingMonth() {
        givenAccount(tenant("2026-10-01", null), List.of());
        TenantBillingHistoryReader reader = tenantBillingHistoryReader("2026-10-27");

        TenantBillingListResponse next = reader.getBillings(1L, 10L, FIRST_PAGE, true);
        TenantBillingListResponse current = reader.getBillings(1L, 10L, FIRST_PAGE, false);

        assertThat(next.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2026-11"), month("2026-10"));
        assertThat(next.items().getFirst().payment()).isNull();
        assertThat(next.items().getFirst().billing().status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
        assertThat(current.items()).extracting(TenantBillingRow::billingMonth).containsExactly(month("2026-10"));
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, 30_000L, 110_000L})
    @DisplayName("다음 달의 활성 0원·부분·완납 기록을 중복 없이 원래 값으로 결합한다")
    void preservesNextMonthPaymentWithoutDuplicatingRows(long amount) {
        Payment payment = PaymentFixture.builder()
                .paymentId(31L)
                .billingMonth(LocalDate.of(2026, 11, 1))
                .paidAt(LocalDate.of(2026, 10, 20))
                .amount(amount)
                .rentAmount(amount == 110_000L ? 100_000L : amount)
                .maintenanceAmount(amount == 110_000L ? 10_000L : 0L)
                .build();
        givenAccount(tenant("2026-10-01", null), List.of(), payment);

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-10-27").getBillings(1L, 10L, FIRST_PAGE, true);

        assertThat(response.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2026-11"), month("2026-10"));
        assertThat(response.items().getFirst()).satisfies(row -> {
            assertThat(row.payment().paymentId()).isEqualTo(31L);
            assertThat(row.payment().amount()).isEqualTo(amount);
            assertThat(row.payment().rentAmount()).isEqualTo(amount == 110_000L ? 100_000L : amount);
            assertThat(row.payment().maintenanceAmount()).isEqualTo(amount == 110_000L ? 10_000L : 0L);
            assertThat(row.payment().paidAt()).isEqualTo(LocalDate.of(2026, 10, 20));
            assertThat(row.billing().paidAmount()).isEqualTo(amount);
            assertThat(row.billing().remainingAmount()).isEqualTo(110_000L - amount);
            assertThat(row.billing().status())
                    .isEqualTo(
                            amount == 110_000L
                                    ? ExternalTenantCollectionStatus.PAID
                                    : ExternalTenantCollectionStatus.SCHEDULED);
        });
    }

    @Test
    @DisplayName("더 먼 양수 선납을 보존하고 다음 달 청구도 합친 후 페이지를 나눈다")
    void keepsFuturePrepaymentsAndPaginatesAfterMerging() {
        givenAccount(
                tenant("2026-10-01", null),
                List.of(),
                payment(1L, "2027-01", 110_000L),
                payment(2L, "2026-12", 110_000L));
        TenantBillingHistoryReader reader = tenantBillingHistoryReader("2026-10-27");

        TenantBillingListResponse all = reader.getBillings(1L, 10L, FIRST_PAGE, true);
        TenantBillingListResponse third = reader.getBillings(1L, 10L, new PageQuery(2, 1), true);
        TenantBillingListResponse last = reader.getBillings(1L, 10L, new PageQuery(3, 1), true);

        assertThat(all.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2027-01"), month("2026-12"), month("2026-11"), month("2026-10"));
        assertThat(third.items()).extracting(TenantBillingRow::billingMonth).containsExactly(month("2026-11"));
        assertThat(third.page()).isEqualTo(3);
        assertThat(third.hasNext()).isTrue();
        assertThat(last.hasNext()).isFalse();
    }

    @Test
    @DisplayName("서울 자정에 다음 귀속월 상한을 바꾸되 상태와 계산 시각은 실제 시각을 쓴다")
    void opensNextBillingMonthAtSeoulMidnight() {
        givenAccount(tenant("2026-10-01", null), List.of());

        TenantBillingListResponse before = readerAt("2026-10-31T14:59:59Z").getBillings(1L, 10L, FIRST_PAGE, true);
        TenantBillingListResponse after = readerAt("2026-10-31T15:00:00Z").getBillings(1L, 10L, FIRST_PAGE, true);

        assertThat(before.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2026-11"), month("2026-10"));
        assertThat(before.calculatedAt()).isEqualTo(LocalDateTime.of(2026, 10, 31, 23, 59, 59));
        assertThat(before.items().getFirst().billing().status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
        assertThat(after.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2026-12"), month("2026-11"), month("2026-10"));
        assertThat(after.calculatedAt()).isEqualTo(LocalDateTime.of(2026, 11, 1, 0, 0));
        assertThat(after.items().get(1).billing().status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
    }

    @Test
    @DisplayName("다음 귀속월에 새 정책을 적용하고 후불 납부일은 그 다음 달로 계산한다")
    void appliesNextMonthPolicyAndPostpaidDueDate() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 10, 1))
                .rentPrice(100_000L)
                .maintenanceFee(10_000L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .build();
        TenantBillingPolicy november = policy("2026-11", 150_000L, 20_000L, 10);
        ReflectionTestUtils.setField(november, "billingTiming", BillingTiming.POSTPAID);
        givenAccount(tenant, List.of(november));

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-10-27").getBillings(1L, 10L, FIRST_PAGE, true);

        assertThat(response.items().getFirst().billing()).satisfies(billing -> {
            assertThat(billing.totalMonthlyCharge()).isEqualTo(170_000L);
            assertThat(billing.paymentDueDate()).isEqualTo(LocalDate.of(2026, 12, 10));
            assertThat(billing.status()).isEqualTo(ExternalTenantCollectionStatus.SCHEDULED);
        });
    }

    @ParameterizedTest
    @CsvSource({"2026-11-01,,2026-11", "2026-10-01,2026-10-31,2026-10"})
    @DisplayName("다음 달 입주 계약은 포함하고 종료 후 빈 청구는 제외한다")
    void respectsContractBoundariesWithNextMonth(String start, String end, String expectedMonth) {
        givenAccount(tenant(start, end), List.of());

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-10-27").getBillings(1L, 10L, FIRST_PAGE, true);

        assertThat(response.items()).extracting(TenantBillingRow::billingMonth).containsExactly(month(expectedMonth));
    }

    @Test
    @DisplayName("일시납의 관리비 없는 비앵커 다음 월은 생략하고 계약 밖 양수 납부는 보존한다")
    void omitsUnbillableOneTimeNextMonthAndPreservesPaymentOutsideContract() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.of(2026, 10, 1))
                .endDate(LocalDate.of(2026, 11, 30))
                .rentPrice(1_200_000L)
                .maintenanceFee(0L)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .build();
        givenAccount(tenant, List.of(), payment(1L, "2026-12", 100_000L));

        TenantBillingListResponse response =
                tenantBillingHistoryReader("2026-10-27").getBillings(1L, 10L, FIRST_PAGE, true);

        assertThat(response.items())
                .extracting(TenantBillingRow::billingMonth)
                .containsExactly(month("2026-12"), month("2026-10"));
        assertThat(response.items().getFirst().billing()).isNull();
        assertThat(response.items().getFirst().payment().amount()).isEqualTo(100_000L);
    }

    private void givenAccount(Tenant tenant, List<TenantBillingPolicy> policies, Payment... payments) {
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant));
        given(billingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(10L)))
                .willReturn(policies);
        given(paymentRepository.findAllByUserIdAndTenantIdInAndDeletedAtIsNull(1L, List.of(10L)))
                .willReturn(List.of(payments));
    }

    private Tenant tenant(String startDate, String endDate) {
        return TenantFixture.builder()
                .tenantId(10L)
                .startDate(LocalDate.parse(startDate))
                .endDate(endDate == null ? null : LocalDate.parse(endDate))
                .rentPrice(100_000L)
                .maintenanceFee(10_000L)
                .paymentDay(5)
                .build();
    }

    private Payment payment(long id, String billingMonth, long amount) {
        return PaymentFixture.builder()
                .paymentId(id)
                .billingMonth(month(billingMonth).atDay(1))
                .paidAt(LocalDate.of(2026, 7, 1))
                .amount(amount)
                .updatedAt(LocalDateTime.of(2026, 9, 8, 11, 0))
                .build();
    }

    private Payment initializedZeroPayment(long id, String billingMonth) {
        return PaymentFixture.builder()
                .paymentId(id)
                .billingMonth(month(billingMonth).atDay(1))
                .paidAt(LocalDate.of(2026, 7, 1))
                .amount(0L)
                .paymentSource(PaymentSource.INITIALIZED)
                .build();
    }

    private TenantBillingPolicy policy(String effectiveMonth, long rent, long maintenance, int paymentDay) {
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .tenantId(10L)
                .effectiveFromMonth(month(effectiveMonth).atDay(1))
                .rentPrice(rent)
                .maintenanceFee(maintenance)
                .paymentDay(paymentDay)
                .build();
        // 실제 저장된 정책은 ID가 있어 같은 시작월의 legacy fallback보다 우선한다.
        ReflectionTestUtils.setField(
                policy,
                "tenantBillingPolicyId",
                (long) month(effectiveMonth).getYear() * 12
                        + month(effectiveMonth).getMonthValue());
        return policy;
    }

    private YearMonth month(String value) {
        return YearMonth.parse(value);
    }

    private TenantBillingHistoryReader tenantBillingHistoryReader(String today) {
        return readerAt(
                LocalDate.parse(today).atTime(12, 0).atZone(SEOUL).toInstant().toString());
    }

    private TenantBillingHistoryReader readerAt(String instant) {
        return new TenantBillingHistoryReader(
                tenantRepository,
                new TenantBillingDataLoader(billingPolicyRepository, paymentRepository),
                Clock.fixed(Instant.parse(instant), SEOUL));
    }
}

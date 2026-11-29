package com.landy.core.rental.alimtalk.application.message;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.rental.alimtalk.domain.type.AlimtalkBlockReason;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkConfirmation;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkMessageFactory;
import com.landy.core.rental.payment.implementation.PaymentAllocationPolicy;
import com.landy.core.rental.payment.implementation.calculation.DefaultPaymentRuleEngine;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.domain.type.ContractType;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;

/**
 * 발송 자격 판정을 회차 청구 합계로만 내리는지 확인한다.
 *
 * <p>임대료 0원 + 관리비만 있는 계약과 연 주기의 비앵커월이 핵심이다. 계약의 현재 rentPrice로 게이트하면 둘 다 조용히
 * 빠지는데, 그 실수는 LD-237이 초기 납부내역 생성에서 이미 한 번 고쳤다.
 */
class AlimtalkMessageFactoryTest {

    private static final String DUE_BODY = "#{세대정보}, 오늘은 #{청구항목} 납부일입니다. 납부하실 금액은 #{납부액}원입니다.";
    private static final String OVERDUE_BODY = "#{세대정보}, #{청구항목} #{납부액}원이 미납 상태입니다. (#{경과일}일 경과)";

    private static final AlimtalkTemplateView DUE_TEMPLATE =
            new AlimtalkTemplateView("pf-test", "due-template", DUE_BODY);
    private static final AlimtalkTemplateView OVERDUE_TEMPLATE =
            new AlimtalkTemplateView("pf-test", "overdue-template", OVERDUE_BODY);

    private final AlimtalkMessageFactory factory = new AlimtalkMessageFactory(
            new TenantBillingDataLoader(null, null), new DefaultPaymentRuleEngine(new PaymentAllocationPolicy()));

    @Test
    void approvedTextMetadataAndActionsUseTheSameBillingValuesAndAreVisibleToExistingClients() {
        ApprovedAlimtalkSnapshot snapshot = new ApprovedAlimtalkSnapshot(
                1,
                "pf-test",
                "template-test",
                "APPROVED",
                "MI",
                "TEXT",
                "#{세입자명}님, #{납부액}원을 납부해 주세요.",
                "#{세대정보} 안내",
                "#{경과일}일 미납",
                "항목: #{청구항목}",
                "안내: #{세입자명}",
                List.of(Map.of("buttonName", "#{세입자명} 확인", "buttonType", "WL", "linkMo", "https://example.com/#{경과일}")),
                List.of(Map.of("name", "납부 #{납부액}", "linkType", "BK")),
                List.of("#{세입자명}"),
                null);

        AlimtalkMessage message = factory.createOverdue(
                        snapshot.toView(),
                        tenant(1_000_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY),
                        "101",
                        BillingData.empty(),
                        LocalDate.of(2026, 9, 18))
                .message();

        assertThat(message.title()).isEqualTo("101호 안내");
        assertThat(message.body()).isEqualTo("홍길동님, 4,000,000원을 납부해 주세요.");
        assertThat(message.previewBody())
                .startsWith("105일 미납\n\n101호 안내\n홍길동님")
                .contains("항목: 임대료", "안내: 홍길동", "버튼: 홍길동 확인 → https://example.com/105", "바로연결: 납부 4,000,000")
                .doesNotContain("#{");
        assertThat(message.toDispatch().title()).isEqualTo(message.title());
        assertThat(message.toDispatch().templateOptions()).isEqualTo(message.templateOptions());
        assertThat(message.variables()).containsKeys("#{세입자명}", "#{세대정보}", "#{경과일}", "#{청구항목}", "#{납부액}");
    }

    @Test
    void actionOnlyAndSubtitleOnlyUnsupportedVariablesBlockBeforeSubmitting() {
        for (String unsupportedPart : List.of("subtitle", "button")) {
            ApprovedAlimtalkSnapshot snapshot = new ApprovedAlimtalkSnapshot(
                    1,
                    "pf-test",
                    "template-test",
                    "APPROVED",
                    "BA",
                    "TEXT",
                    "#{납부액}원 안내",
                    "제목",
                    unsupportedPart.equals("subtitle") ? "#{미지원}" : "부제목",
                    null,
                    null,
                    unsupportedPart.equals("button")
                            ? List.of(Map.of("buttonName", "#{미지원}", "buttonType", "BK"))
                            : List.of(),
                    List.of(),
                    List.of(),
                    null);
            assertThat(factory.createOverdue(
                                    snapshot.toView(),
                                    tenant(1_000_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY),
                                    "101",
                                    BillingData.empty(),
                                    LocalDate.of(2026, 9, 18))
                            .blockReason())
                    .isEqualTo(AlimtalkBlockReason.UNAVAILABLE);
        }
    }

    @Test
    void alreadyVisibleApprovedTitleIsNotDuplicatedAndBasicSnapshotOmitsTitle() {
        for (String form : List.of("NONE", "TEXT")) {
            ApprovedAlimtalkSnapshot snapshot = new ApprovedAlimtalkSnapshot(
                    1,
                    "pf-test",
                    "template-test",
                    "APPROVED",
                    "BA",
                    form,
                    "제목\n승인 내용",
                    form.equals("TEXT") ? "제목" : null,
                    form.equals("TEXT") ? "부제목" : null,
                    null,
                    null,
                    List.of(),
                    List.of(),
                    List.of(),
                    null);
            AlimtalkMessage message = factory.createOverdue(
                            snapshot.toView(),
                            tenant(1_000_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY),
                            "101",
                            BillingData.empty(),
                            LocalDate.of(2026, 9, 18))
                    .message();
            assertThat(message.previewBody()).isEqualTo(form.equals("TEXT") ? "부제목\n\n제목\n승인 내용" : "제목\n승인 내용");
            assertThat(message.toDispatch().title()).isEqualTo(form.equals("TEXT") ? "제목" : null);
        }
    }

    @Test
    void confirmationCoversPresentationAndActionsAndLegacyNullMetadataRetainsItsToken() {
        AlimtalkMessage legacy = new AlimtalkMessage(
                AlimtalkType.OVERDUE,
                7L,
                YearMonth.of(2026, 9),
                100_000L,
                3,
                "01012345678",
                "pf-test",
                "template-test",
                Map.of("#{납부액}", "100,000"),
                "기존 승인 본문");
        assertThat(legacy.title()).isNull();
        assertThat(legacy.toDispatch().templateOptions()).isEmpty();
        assertThat(AlimtalkConfirmation.token(legacy))
                .isEqualTo("363c1748561e5c59b4c74f9600ed500b951357d5a6f9579bb7b238233d0318e5");
        AlimtalkTemplatePresentation approved = new AlimtalkTemplatePresentation("BA", "TEXT", "부제목", "부가", "광고");
        AlimtalkMessage original = new AlimtalkMessage(
                legacy.type(),
                legacy.tenantId(),
                legacy.billingMonth(),
                legacy.amount(),
                legacy.daysOverdue(),
                legacy.phone(),
                legacy.pfId(),
                legacy.templateId(),
                legacy.variables(),
                legacy.body(),
                List.of(),
                "제목",
                Map.of(),
                approved);
        AlimtalkMessage changed = new AlimtalkMessage(
                legacy.type(),
                legacy.tenantId(),
                legacy.billingMonth(),
                legacy.amount(),
                legacy.daysOverdue(),
                legacy.phone(),
                legacy.pfId(),
                legacy.templateId(),
                legacy.variables(),
                legacy.body(),
                List.of(),
                "제목",
                Map.of("buttons", List.of(Map.of("buttonName", "확인", "buttonType", "BK"))),
                approved);
        assertThat(AlimtalkConfirmation.token(changed)).isNotEqualTo(AlimtalkConfirmation.token(original));
        assertThat(changed).isNotEqualTo(original);
        assertThat(original.previewBody()).isEqualTo("부제목\n\n제목\n기존 승인 본문\n\n부가\n\n광고");
    }

    @Test
    @DisplayName("임대료 없이 관리비만 있는 계약도 납부일 안내 대상이다")
    void maintenanceOnlyContractIsStillDue() {
        Tenant tenant = tenant(0L, 100_000L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY);

        AlimtalkResolution resolution =
                factory.createDue(DUE_TEMPLATE, tenant, "101", BillingData.empty(), LocalDate.of(2026, 9, 5));

        assertThat(resolution.isSendable()).isTrue();
        assertThat(resolution.message().amount()).isEqualTo(100_000L);
        assertThat(resolution.message().variables())
                .containsEntry("#{청구항목}", "관리비")
                .containsEntry("#{납부액}", "100,000")
                .containsEntry("#{세대정보}", "101호 홍길동님")
                .doesNotContainKeys("#{경과일}", "#{세입자명}");
        assertThat(resolution.message().body()).isEqualTo("101호 홍길동님, 오늘은 관리비 납부일입니다. 납부하실 금액은 100,000원입니다.");
    }

    @Test
    @DisplayName("임대료와 관리비가 함께 있으면 두 항목을 모두 문구에 쓴다")
    void rentAndMaintenanceUseCombinedChargeSubject() {
        Tenant tenant = tenant(1_000_000L, 100_000L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY);

        AlimtalkResolution resolution =
                factory.createDue(DUE_TEMPLATE, tenant, "101", BillingData.empty(), LocalDate.of(2026, 9, 5));

        assertThat(resolution.message().variables()).containsEntry("#{청구항목}", "임대료·관리비");
        assertThat(resolution.message().amount()).isEqualTo(1_100_000L);
    }

    @Test
    @DisplayName("회차 청구액이 0원이면 보내지 않는다")
    void zeroChargeInstallmentIsNotSendable() {
        Tenant tenant = tenant(0L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY);

        AlimtalkResolution resolution =
                factory.createDue(DUE_TEMPLATE, tenant, "101", BillingData.empty(), LocalDate.of(2026, 9, 5));

        assertThat(resolution.isSendable()).isFalse();
        assertThat(resolution.blockReason()).isEqualTo(AlimtalkBlockReason.NO_CHARGE);
    }

    @Test
    @DisplayName("부분 납부는 남은 금액으로, 완납은 발송 대상에서 제외한다")
    void partiallyPaidUsesRemainingAmountAndFullyPaidIsBlocked() {
        Tenant tenant = tenant(1_000_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY);
        LocalDate today = LocalDate.of(2026, 9, 5);

        AlimtalkResolution partial = factory.createDue(
                DUE_TEMPLATE,
                tenant,
                "101",
                new BillingData(List.of(), Map.of(YearMonth.of(2026, 9), 400_000L)),
                today);
        assertThat(partial.message().amount()).isEqualTo(600_000L);

        AlimtalkResolution paid = factory.createDue(
                DUE_TEMPLATE,
                tenant,
                "101",
                new BillingData(List.of(), Map.of(YearMonth.of(2026, 9), 1_000_000L)),
                today);
        assertThat(paid.isSendable()).isFalse();
        assertThat(paid.blockReason()).isEqualTo(AlimtalkBlockReason.NO_OUTSTANDING);
    }

    @Test
    @DisplayName("후불 계약은 직전 귀속월의 납부일에 안내한다")
    void postpaidUsesPreviousBillingMonth() {
        Tenant tenant = tenant(700_000L, 0L, 10, BillingTiming.POSTPAID, BillingCycle.MONTHLY);

        AlimtalkResolution resolution =
                factory.createDue(DUE_TEMPLATE, tenant, "101", BillingData.empty(), LocalDate.of(2026, 9, 10));

        assertThat(resolution.isSendable()).isTrue();
        assertThat(resolution.message().billingMonth()).isEqualTo(YearMonth.of(2026, 8));
    }

    @Test
    @DisplayName("연 주기 계약의 비앵커월은 관리비만 청구되므로 문구도 관리비다")
    void yearlyNonAnchorMonthChargesMaintenanceOnly() {
        Tenant tenant = Tenant.builder()
                .userId(1L)
                .propertyId(1L)
                .roomId(1L)
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(12_000_000L)
                .maintenanceFee(80_000L)
                .depositAmount(0L)
                .paymentDay(5)
                .billingTiming(BillingTiming.PREPAID)
                .rentBillingCycle(BillingCycle.ONE_TIME)
                .startDate(LocalDate.of(2026, 6, 1))
                .endDate(LocalDate.of(2027, 5, 31))
                .build();

        AlimtalkResolution anchor =
                factory.createDue(DUE_TEMPLATE, tenant, "101", BillingData.empty(), LocalDate.of(2026, 6, 5));
        assertThat(anchor.message().variables()).containsEntry("#{청구항목}", "임대료·관리비");
        assertThat(anchor.message().amount()).isEqualTo(12_080_000L);

        AlimtalkResolution nonAnchor =
                factory.createDue(DUE_TEMPLATE, tenant, "101", BillingData.empty(), LocalDate.of(2026, 9, 5));
        assertThat(nonAnchor.message().variables()).containsEntry("#{청구항목}", "관리비");
        assertThat(nonAnchor.message().amount()).isEqualTo(80_000L);
    }

    @Test
    @DisplayName("오늘이 어느 회차의 납부일도 아니면 보내지 않는다")
    void otherDaysAreNotDue() {
        Tenant tenant = tenant(1_000_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY);

        AlimtalkResolution resolution =
                factory.createDue(DUE_TEMPLATE, tenant, "101", BillingData.empty(), LocalDate.of(2026, 9, 6));

        assertThat(resolution.blockReason()).isEqualTo(AlimtalkBlockReason.NOT_DUE_TODAY);
    }

    @Test
    @DisplayName("계약이 끝나면 청구 회차가 없어 납부일 안내가 자동으로 멈춘다")
    void endedContractStopsDueAlimtalk() {
        Tenant tenant = Tenant.builder()
                .userId(1L)
                .propertyId(1L)
                .roomId(1L)
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(1_000_000L)
                .maintenanceFee(0L)
                .depositAmount(0L)
                .paymentDay(5)
                .billingTiming(BillingTiming.PREPAID)
                .rentBillingCycle(BillingCycle.MONTHLY)
                .startDate(LocalDate.of(2026, 6, 1))
                .endDate(LocalDate.of(2026, 8, 31))
                .build();

        AlimtalkResolution resolution =
                factory.createDue(DUE_TEMPLATE, tenant, "101", BillingData.empty(), LocalDate.of(2026, 9, 5));

        assertThat(resolution.isSendable()).isFalse();
    }

    @Test
    @DisplayName("미납 안내는 전체 미정산 잔액을 합치고 가장 오래된 회차의 경과일을 쓴다")
    void overdueUsesEveryOutstandingInstallment() {
        Tenant tenant = tenant(1_000_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY);

        AlimtalkResolution resolution =
                factory.createOverdue(OVERDUE_TEMPLATE, tenant, "101", BillingData.empty(), LocalDate.of(2026, 9, 18));

        assertThat(resolution.isSendable()).isTrue();
        assertThat(resolution.message().type()).isEqualTo(AlimtalkType.OVERDUE);
        assertThat(resolution.message().billingMonth()).isEqualTo(YearMonth.of(2026, 6));
        assertThat(resolution.message().daysOverdue()).isEqualTo(105);
        assertThat(resolution.message().amount()).isEqualTo(4_000_000L);
        assertThat(resolution.message().variables()).containsEntry("#{납부액}", "4,000,000");
        assertThat(resolution.message().body()).contains("4,000,000", "105일 경과");
    }

    @Test
    @DisplayName("승인된 미납 문구의 세입자명과 전체 미납액은 미리보기와 실제 공급자 변수에 동일하게 반영된다")
    void approvedOverdueBodyResolvesTenantNameAndWholeOutstandingForTheProvider() {
        String approvedBody = """
                미납 알림

                임대료 미납 안내
                #{세입자명}님,
                납부일이 #{경과일}일 지났습니다. ⏰

                - 세대 정보: #{세대정보}
                - 납부액: 총 #{납부액}원

                본 메시지는 임대인의 요청으로 Landy를 통해 발송되었습니다.

                이미 납부하셨다면 별도 조치하지 않으셔도 됩니다.""";
        String expectedBody = """
                미납 알림

                임대료 미납 안내
                홍길동님,
                납부일이 105일 지났습니다. ⏰

                - 세대 정보: 101호
                - 납부액: 총 4,000,000원

                본 메시지는 임대인의 요청으로 Landy를 통해 발송되었습니다.

                이미 납부하셨다면 별도 조치하지 않으셔도 됩니다.""";
        Tenant tenant = tenant(1_000_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY);
        AlimtalkTemplateView template = new AlimtalkTemplateView("pf-test", "approved-overdue", approvedBody);

        AlimtalkResolution resolution =
                factory.createOverdue(template, tenant, "101", BillingData.empty(), LocalDate.of(2026, 9, 18));

        assertThat(resolution.isSendable()).isTrue();
        assertThat(resolution.message().amount()).isEqualTo(4_000_000L);
        assertThat(resolution.message().coveredInstallments()).hasSize(4);
        assertThat(resolution.message().body()).isEqualTo(expectedBody).doesNotContain("#{");
        Map<String, String> providerVariables =
                resolution.message().toDispatch().variables();
        assertThat(providerVariables)
                .containsOnlyKeys("#{세입자명}", "#{세대정보}", "#{경과일}", "#{납부액}")
                .containsEntry("#{세입자명}", "홍길동")
                .containsEntry("#{세대정보}", "101호")
                .containsEntry("#{납부액}", "4,000,000");
        String renderedProviderBody = approvedBody;
        for (Map.Entry<String, String> variable : providerVariables.entrySet()) {
            renderedProviderBody = renderedProviderBody.replace(variable.getKey(), variable.getValue());
        }
        assertThat(renderedProviderBody).isEqualTo(expectedBody).doesNotContain("#{");
    }

    @Test
    @DisplayName("지원하지 않는 템플릿 변수가 남으면 원문을 발송하지 않고 설정 확인 대상으로 차단한다")
    void unresolvedTemplateVariablesAreNotSendable() {
        AlimtalkTemplateView template =
                new AlimtalkTemplateView("pf-test", "unknown-variable", "#{세입자명}님, #{납부액}원을 #{미지원변수}로 납부해 주세요.");

        AlimtalkResolution resolution = factory.createOverdue(
                template,
                tenant(1_000_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY),
                "101",
                BillingData.empty(),
                LocalDate.of(2026, 9, 18));

        assertThat(resolution.isSendable()).isFalse();
        assertThat(resolution.blockReason()).isEqualTo(AlimtalkBlockReason.UNAVAILABLE);
    }

    @Test
    @DisplayName("미납 합계는 과거 정책과 부분 납부를 반영하며 완납월과 아직 납부일이 오지 않은 월을 제외한다")
    void overdueUsesHistoricalRemainingAmountsAndExcludesPaidAndFutureCharges() {
        Tenant tenant = tenant(1_500_000L, 100_000L, 25, BillingTiming.PREPAID, BillingCycle.MONTHLY);
        BillingData billingData = new BillingData(
                List.of(
                        policy(LocalDate.of(2026, 6, 1), 600_000L, 40_000L, 5),
                        policy(LocalDate.of(2026, 7, 1), 720_000L, 60_000L, 5),
                        policy(LocalDate.of(2026, 9, 1), 1_500_000L, 100_000L, 25)),
                Map.of(YearMonth.of(2026, 6), 640_000L, YearMonth.of(2026, 7), 400_000L));

        AlimtalkResolution resolution =
                factory.createOverdue(OVERDUE_TEMPLATE, tenant, "101", billingData, LocalDate.of(2026, 9, 18));

        assertThat(resolution.isSendable()).isTrue();
        assertThat(resolution.message().billingMonth()).isEqualTo(YearMonth.of(2026, 7));
        assertThat(resolution.message().amount()).isEqualTo(1_160_000L);
        assertThat(resolution.message().variables()).containsEntry("#{납부액}", "1,160,000");
        assertThat(resolution.message().coveredInstallments())
                .extracting(AlimtalkInvoiceInstallment::billingMonth)
                .containsExactly(YearMonth.of(2026, 7), YearMonth.of(2026, 8));
        assertThat(resolution.message().coveredInstallments().getFirst().paidAmount())
                .isEqualTo(400_000L);
        assertThat(resolution.message().coveredInstallments().getFirst().remainingAmount())
                .isEqualTo(380_000L);
    }

    @Test
    @DisplayName("일시납 계약도 임대료를 재청구하지 않고 도래한 회차의 남은 관리비까지 합친다")
    void oneTimeContractDoesNotRepeatRentAndIncludesRemainingMaintenance() {
        Tenant tenant = tenant(12_000_000L, 80_000L, 5, BillingTiming.PREPAID, BillingCycle.ONE_TIME);
        BillingData billingData = new BillingData(
                List.of(),
                Map.of(
                        YearMonth.of(2026, 6), 12_000_000L,
                        YearMonth.of(2026, 7), 80_000L,
                        YearMonth.of(2026, 8), 30_000L));

        AlimtalkResolution resolution =
                factory.createOverdue(OVERDUE_TEMPLATE, tenant, "101", billingData, LocalDate.of(2026, 9, 1));

        assertThat(resolution.isSendable()).isTrue();
        assertThat(resolution.message().amount()).isEqualTo(130_000L);
        assertThat(resolution.message().variables()).containsEntry("#{납부액}", "130,000");
        assertThat(resolution.message().coveredInstallments())
                .extracting(AlimtalkInvoiceInstallment::billingMonth)
                .containsExactly(YearMonth.of(2026, 6), YearMonth.of(2026, 8));
        assertThat(resolution.message().variables().get("#{청구항목}"))
                .contains("2026년 6월", "2026년 8월")
                .doesNotContain("7월", "6월~8월");
    }

    @Test
    @DisplayName("관리비만 있는 계약의 미납도 여러 월의 남은 금액을 합친다")
    void overdueAggregatesMaintenanceOnlyContract() {
        Tenant tenant = tenant(0L, 80_000L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY);
        BillingData billingData =
                new BillingData(List.of(), Map.of(YearMonth.of(2026, 6), 80_000L, YearMonth.of(2026, 7), 50_000L));

        AlimtalkResolution resolution =
                factory.createOverdue(OVERDUE_TEMPLATE, tenant, "101", billingData, LocalDate.of(2026, 9, 18));

        assertThat(resolution.isSendable()).isTrue();
        assertThat(resolution.message().amount()).isEqualTo(190_000L);
        assertThat(resolution.message().variables().get("#{청구항목}")).contains("관리비");
    }

    @Test
    @DisplayName("미정산 회차가 없으면 미납 안내를 보내지 않는다")
    void noOutstandingBlocksOverdue() {
        Tenant tenant = tenant(1_000_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY);
        BillingData paid = new BillingData(
                List.of(),
                Map.of(
                        YearMonth.of(2026, 6), 1_000_000L,
                        YearMonth.of(2026, 7), 1_000_000L,
                        YearMonth.of(2026, 8), 1_000_000L,
                        YearMonth.of(2026, 9), 1_000_000L));

        AlimtalkResolution resolution =
                factory.createOverdue(OVERDUE_TEMPLATE, tenant, "101", paid, LocalDate.of(2026, 9, 18));

        assertThat(resolution.blockReason()).isEqualTo(AlimtalkBlockReason.NO_OUTSTANDING);
    }

    @Test
    @DisplayName("주차 계약은 주차비로 표기한다")
    void parkingContractUsesParkingChargeSubject() {
        Tenant tenant = Tenant.builder()
                .userId(1L)
                .propertyId(1L)
                .roomId(1L)
                .contractType(ContractType.PARKING)
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(100_000L)
                .maintenanceFee(0L)
                .depositAmount(0L)
                .paymentDay(5)
                .billingTiming(BillingTiming.PREPAID)
                .rentBillingCycle(BillingCycle.MONTHLY)
                .startDate(LocalDate.of(2026, 6, 1))
                .build();

        AlimtalkResolution resolution =
                factory.createDue(DUE_TEMPLATE, tenant, null, BillingData.empty(), LocalDate.of(2026, 9, 5));

        assertThat(resolution.message().variables())
                .containsEntry("#{청구항목}", "주차비")
                .containsEntry("#{세대정보}", "주차 홍길동님");
    }

    @ParameterizedTest
    @ValueSource(strings = {"02-123-4567", "031-234-5678", "051-2345-6789"})
    @DisplayName("유효한 지역번호 계약 연락처도 알림톡 수신 대상은 아니다")
    void nonMobilePhoneIsBlocked(String phone) {
        Tenant tenant = tenant(1_000_000L, 0L, 5, BillingTiming.PREPAID, BillingCycle.MONTHLY);
        tenant.update(null, phone, null, null, null, null, null, null, false, null);

        AlimtalkResolution resolution =
                factory.createDue(DUE_TEMPLATE, tenant, "101", BillingData.empty(), LocalDate.of(2026, 9, 5));

        assertThat(resolution.blockReason()).isEqualTo(AlimtalkBlockReason.PHONE_INVALID);
    }

    private TenantBillingPolicy policy(LocalDate effectiveFrom, long rent, long maintenance, int paymentDay) {
        TenantBillingPolicy policy = TenantBillingPolicy.builder()
                .effectiveFromMonth(effectiveFrom)
                .rentPrice(rent)
                .maintenanceFee(maintenance)
                .paymentDay(paymentDay)
                .billingTiming(BillingTiming.PREPAID)
                .rentBillingCycle(BillingCycle.MONTHLY)
                .build();
        ReflectionTestUtils.setField(policy, "tenantBillingPolicyId", (long) effectiveFrom.getMonthValue());
        return policy;
    }

    private Tenant tenant(
            long rentPrice, long maintenanceFee, int paymentDay, BillingTiming timing, BillingCycle cycle) {
        return Tenant.builder()
                .userId(1L)
                .propertyId(1L)
                .roomId(1L)
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(rentPrice)
                .maintenanceFee(maintenanceFee)
                .depositAmount(0L)
                .paymentDay(paymentDay)
                .billingTiming(timing)
                .rentBillingCycle(cycle)
                .endDate(cycle == BillingCycle.ONE_TIME ? LocalDate.of(2027, 5, 31) : null)
                .startDate(LocalDate.of(2026, 6, 1))
                .build();
    }
}

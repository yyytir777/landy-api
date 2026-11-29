package com.landy.core.rental.contract.implementation.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

class ContractPdfFieldMapperTest {

    @Test
    void mapsOnlyStoredDataAndDerivesLeaseKind() {
        ContractPdfValues values = new ContractPdfFieldMapper(java.time.Clock.fixed(
                        java.time.Instant.parse("2026-10-06T16:00:00Z"), java.time.ZoneId.of("Asia/Seoul")))
                .map(ContractPdfSamples.full());
        assertThat(values.text())
                .containsEntry("tenant.name", "김임차")
                .containsEntry("contract.date", "2026년 10월 7일")
                .containsEntry("managementFee", "월 관리비: 금 십만 (₩ 100,000)원")
                .containsEntry("monthlyRent", "금 오십만 (₩ 500,000)원정은 선불로 매월 25일에 지불한다.")
                .containsEntry("landlord.phone", "010-1234-5678")
                .containsEntry("property.detailAddress", "301호")
                .doesNotContainKeys(
                        "landlord.header",
                        "contractPayment.words",
                        "specialTerms",
                        "broker.0.address",
                        "property.landArea");
        assertThat(values.checks()).containsExactly("leaseKind.MONTHLY");
    }

    @Test
    void alwaysSelectsMonthlyRegardlessOfDepositOrRentAmount() {
        var sample = ContractPdfSamples.full();
        for (long deposit : new long[] {0L, 100000000L}) {
            for (long rent : new long[] {0L, 500000L}) {
                var request = new com.landy.usecases.rental.contract.application.dto.ContractPdfRequest(
                        sample.templateVersion(),
                        sample.landlordPhone(),
                        sample.tenantName(),
                        sample.tenantPhone(),
                        sample.propertyAddress(),
                        sample.roomName(),
                        deposit,
                        rent,
                        sample.managementFee(),
                        sample.paymentDay(),
                        sample.rentBillingCycle(),
                        sample.billingTiming(),
                        sample.startDate(),
                        sample.endDate());
                assertThat(new ContractPdfFieldMapper(java.time.Clock.fixed(
                                        java.time.Instant.parse("2026-10-06T16:00:00Z"),
                                        java.time.ZoneId.of("Asia/Seoul")))
                                .map(request)
                                .checks())
                        .containsExactly("leaseKind.MONTHLY");
            }
        }
    }

    @Test
    void rendersPostpaidRent() {
        var values = new ContractPdfFieldMapper(java.time.Clock.fixed(
                        java.time.Instant.parse("2026-10-06T16:00:00Z"), java.time.ZoneId.of("Asia/Seoul")))
                .map(ContractPdfSamples.full(ExternalBillingTiming.POSTPAID));
        assertThat(values.text().get("monthlyRent")).contains("후불로 매월 25일").doesNotContain("선불로");
    }

    @Test
    void formatsMoneyWithoutOverflowOrDuplicatingSuffix() {
        assertThat(ContractPdfFieldMapper.koreanMoney(0L)).isEqualTo("영");
        assertThat(ContractPdfFieldMapper.koreanMoney(100000000L)).isEqualTo("일억");
        assertThat(ContractPdfFieldMapper.koreanMoney(123456789L)).isEqualTo("일억이천삼백사십오만육천칠백팔십구");
        assertThat(ContractPdfFieldMapper.koreanMoney(Long.MAX_VALUE)).isEqualTo("구백이십이경삼천삼백칠십이조삼백육십팔억오천사백칠십칠만오천팔백칠");
    }
}

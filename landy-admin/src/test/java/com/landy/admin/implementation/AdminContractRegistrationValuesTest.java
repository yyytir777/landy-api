package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.domain.type.ContractOcrBillingCycle;
import com.landy.contractocr.domain.type.ContractOcrBillingTiming;
import com.landy.contractocr.domain.type.ContractOcrContractType;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;

/** 계약서 등록 값의 보완과 검증이 사용자 앱 등록과 같은 조건·오류로 판정되는지 확인한다. */
class AdminContractRegistrationValuesTest {

    private static final UUID DOCUMENT_ID = UUID.randomUUID();

    private final AdminContractStoredDraftReader storedDraftReader = mock(AdminContractStoredDraftReader.class);
    private final ContractOcrDraftArtifactReader draftReader = mock(ContractOcrDraftArtifactReader.class);
    private final AdminContractRegistrationValues values =
            new AdminContractRegistrationValues(storedDraftReader, draftReader);

    @Test
    void completeValuesPassAsIs() {
        ContractOcrDraftValues complete = valid();

        assertThat(values.validate(complete)).isSameAs(complete);
        assertThat(values.resolveRegistrationFields(7L, DOCUMENT_ID, complete)).isSameAs(complete);
        assertThat(values.resolveRegistrationFields(7L, DOCUMENT_ID, null)).isNull();
        verifyNoInteractions(storedDraftReader, draftReader);
    }

    @Test
    void parkingMayOmitTheRoomNumber() {
        ContractOcrDraftValues parking = copy(valid(), "roomNumber", null, ContractOcrContractType.PARKING);

        assertThat(values.validate(parking)).isSameAs(parking);
    }

    @ParameterizedTest
    @MethodSource("invalidValues")
    void invalidValuesAreDraftInvalid(String reason, ContractOcrDraftValues invalid) {
        assertThatThrownBy(() -> values.validate(invalid))
                .as(reason)
                .isInstanceOf(ContractOcrException.class)
                .extracting("errorCode")
                .isEqualTo(ContractOcrErrorCode.CONTRACT_OCR_DRAFT_INVALID);
    }

    @Test
    void omittedFieldsWithoutAnActiveDraftKeepTheStoredDraftError() {
        ContractOcrDraftValues requested = new ContractOcrDraftValues(
                "임차인", "101", "010-1234-5678", 500000L, 0L, 0L, 10, null, null, LocalDate.of(2026, 9, 1), null);
        ContractOcrException unavailable =
                ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DRAFT_NOT_AVAILABLE);
        when(storedDraftReader.requireActiveDraft(7L, DOCUMENT_ID)).thenThrow(unavailable);

        assertThatThrownBy(() -> values.resolveRegistrationFields(7L, DOCUMENT_ID, requested))
                .isSameAs(unavailable);
        verifyNoInteractions(draftReader);
    }

    private static Stream<Arguments> invalidValues() {
        ContractOcrDraftValues valid = valid();
        return Stream.of(
                Arguments.of("값 없음", null),
                Arguments.of(
                        "기간 역전", with(valid, v -> copyDates(v, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 8, 31)))),
                Arguments.of("이름 공백", copy(valid, "name", " ", ContractOcrContractType.ROOM)),
                Arguments.of("주차 외 호실 공백", copy(valid, "roomNumber", " ", ContractOcrContractType.ROOM)),
                Arguments.of("연락처 없음", copy(valid, "phone", null, ContractOcrContractType.ROOM)),
                Arguments.of("임대료 없음", amounts(valid, null, 0L, 0L, 10)),
                Arguments.of("보증금 없음", amounts(valid, 1L, 0L, null, 10)),
                Arguments.of("납부일 없음", amounts(valid, 1L, 0L, 0L, null)),
                Arguments.of("시작일 없음", with(valid, v -> copyDates(v, null, null))),
                Arguments.of("납부일 0", amounts(valid, 1L, 0L, 0L, 0)),
                Arguments.of("납부일 32", amounts(valid, 1L, 0L, 0L, 32)),
                Arguments.of("음수 임대료", amounts(valid, -1L, 0L, 0L, 10)),
                Arguments.of("음수 보증금", amounts(valid, 1L, 0L, -1L, 10)),
                Arguments.of("음수 관리비", amounts(valid, 1L, -1L, 0L, 10)));
    }

    private static ContractOcrDraftValues valid() {
        return new ContractOcrDraftValues(
                "임차인",
                "101",
                "010-1234-5678",
                500000L,
                null,
                1000000L,
                10,
                ContractOcrBillingTiming.PREPAID,
                ContractOcrBillingCycle.MONTHLY,
                LocalDate.of(2026, 9, 1),
                null,
                ContractOcrContractType.ROOM,
                false,
                null);
    }

    private static ContractOcrDraftValues with(
            ContractOcrDraftValues values, UnaryOperator<ContractOcrDraftValues> change) {
        return change.apply(values);
    }

    private static ContractOcrDraftValues copy(
            ContractOcrDraftValues v, String field, String value, ContractOcrContractType type) {
        return new ContractOcrDraftValues(
                field.equals("name") ? value : v.name(),
                field.equals("roomNumber") ? value : v.roomNumber(),
                field.equals("phone") ? value : v.phone(),
                v.rentPrice(),
                v.maintenanceFee(),
                v.depositAmount(),
                v.paymentDay(),
                v.billingTiming(),
                v.rentBillingCycle(),
                v.startDate(),
                v.endDate(),
                type,
                type == ContractOcrContractType.PARKING,
                v.vehicleNumber());
    }

    private static ContractOcrDraftValues copyDates(ContractOcrDraftValues v, LocalDate start, LocalDate end) {
        return new ContractOcrDraftValues(
                v.name(),
                v.roomNumber(),
                v.phone(),
                v.rentPrice(),
                v.maintenanceFee(),
                v.depositAmount(),
                v.paymentDay(),
                v.billingTiming(),
                v.rentBillingCycle(),
                start,
                end,
                v.contractType(),
                v.parkingEnabled(),
                v.vehicleNumber());
    }

    private static ContractOcrDraftValues amounts(
            ContractOcrDraftValues v, Long rent, Long maintenance, Long deposit, Integer paymentDay) {
        return new ContractOcrDraftValues(
                v.name(),
                v.roomNumber(),
                v.phone(),
                rent,
                maintenance,
                deposit,
                paymentDay,
                v.billingTiming(),
                v.rentBillingCycle(),
                v.startDate(),
                v.endDate(),
                v.contractType(),
                v.parkingEnabled(),
                v.vehicleNumber());
    }
}

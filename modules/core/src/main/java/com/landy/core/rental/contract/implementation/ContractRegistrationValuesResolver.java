package com.landy.core.rental.contract.implementation;

import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.application.ContractDraftReader;
import com.landy.core.rental.contract.application.ContractStoredDocumentSnapshot;
import com.landy.core.rental.contract.application.dto.ContractDraftArtifact;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.ContractDraftValues;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

/** 임차인 등록 전에 생략된 등록 필드를 보관 draft에서 보완하고 필수값·금액·납부일·계약 기간을 검증한다. 보완 시 S3 draft를 읽는다. */
@Component
@RequiredArgsConstructor
public class ContractRegistrationValuesResolver {

    private final ContractStoredDocumentManager contractStoredDocumentManager;
    private final ContractDraftReader draftReader;

    /** 임차인 생성에 필요한 검수값과 금액·납부일·계약 기간을 확인한다. 주차 계약의 호실 생략은 허용한다. */
    public ContractDraftValues validate(ContractDraftValues values) {
        if (values == null
                || values.hasInvalidContractPeriod()
                || isBlank(values.name())
                || values.resolvedContractType() != ExternalContractType.PARKING && isBlank(values.roomNumber())
                || isBlank(values.phone())
                || values.rentPrice() == null
                || values.depositAmount() == null
                || values.paymentDay() == null
                || values.startDate() == null
                || values.paymentDay() < 1
                || values.paymentDay() > 31
                || values.rentPrice() < 0
                || values.depositAmount() < 0
                || values.maintenanceFee() != null && values.maintenanceFee() < 0) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_DRAFT_INVALID);
        }
        return values;
    }

    /** 구버전 요청이 등록 필드를 생략한 경우에만 소유 보관 draft를 읽어 누락값을 보완한다. */
    public ContractDraftValues resolveRegistrationFields(
            Long userId, UUID documentId, ContractDraftValues requestedValues) {
        if (requestedValues == null || !requestedValues.hasMissingRegistrationFields()) {
            return requestedValues;
        }
        ContractStoredDocumentSnapshot storedDocument =
                contractStoredDocumentManager.getActiveOwned(userId, documentId);
        ContractDraftArtifact storedDraft = draftReader.read(storedDocument.draftReference());
        ContractDraftValues storedValues = storedDraft.values();
        return requestedValues.inheritMissingRegistrationFieldsFrom(storedValues);
    }

    /** 누락된 문자열과 공백 문자열을 같은 필수값 누락으로 판단한다. */
    private boolean isBlank(String value) {
        return Objects.toString(value, "").isBlank();
    }
}

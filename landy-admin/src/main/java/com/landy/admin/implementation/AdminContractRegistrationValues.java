package com.landy.admin.implementation;

import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.dto.ContractOcrDraftValues;
import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;
import com.landy.contractocr.domain.type.ContractOcrContractType;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.infra.s3.ContractOcrDraftArtifactReader;

/**
 * 계약서로 임차인을 등록하기 전에 생략된 등록 필드를 보관 draft에서 보완하고 필수값·금액·납부일·계약 기간을 검증한다. 보완 시
 * S3 draft를 읽는다.
 *
 * <p>사용자 앱의 계약서 등록과 같은 입력이 같은 임차인 행이 되도록 보완 조건·상속 규칙·검증 항목과 오류(초안 값 오류)를 같게 둔다.
 * 등록 영수증의 payload 해시는 보완 전 요청 값으로 계산하므로 보완 결과는 해시에 쓰지 않는다.
 */
@Component
@RequiredArgsConstructor
public class AdminContractRegistrationValues {

    private final AdminContractStoredDraftReader adminContractStoredDraftReader;
    private final ContractOcrDraftArtifactReader contractOcrDraftArtifactReader;

    /** 임차인 생성에 필요한 검수값과 금액·납부일·계약 기간을 확인한다. 주차 계약의 호실 생략은 허용한다. */
    public ContractOcrDraftValues validate(ContractOcrDraftValues values) {
        if (values == null
                || values.hasInvalidContractPeriod()
                || isBlank(values.name())
                || values.resolvedContractType() != ContractOcrContractType.PARKING && isBlank(values.roomNumber())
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
            throw ContractOcrException.of(ContractOcrErrorCode.CONTRACT_OCR_DRAFT_INVALID);
        }
        return values;
    }

    /** 구버전 요청이 등록 필드를 생략한 경우에만 소유 보관 draft를 읽어 누락값을 보완한다. */
    public ContractOcrDraftValues resolveRegistrationFields(
            Long userId, UUID documentId, ContractOcrDraftValues requestedValues) {
        if (requestedValues == null || !requestedValues.hasMissingRegistrationFields()) {
            return requestedValues;
        }
        ContractOcrArtifactReference draftReference =
                adminContractStoredDraftReader.requireActiveDraft(userId, documentId);
        ContractOcrDraftValues storedValues =
                contractOcrDraftArtifactReader.read(draftReference).values();
        return requestedValues.inheritMissingRegistrationFieldsFrom(storedValues);
    }

    /** 누락된 문자열과 공백 문자열을 같은 필수값 누락으로 판단한다. */
    private boolean isBlank(String value) {
        return Objects.toString(value, "").isBlank();
    }
}

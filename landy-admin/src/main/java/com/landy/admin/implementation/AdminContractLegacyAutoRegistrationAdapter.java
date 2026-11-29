package com.landy.admin.implementation;

import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.global.exception.AdminException;
import com.landy.contractocr.application.ContractOcrLegacyAutoRegistrationPort;
import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;
import com.landy.contractocr.global.exception.ContractOcrRegistrationRejectedException;

/**
 * contract-ocr의 이전 자동 등록 포트를 관리자 계약서 임차인 등록에 연결한다.
 *
 * <p>등록은 관리자 수동 검수와 같은 등록 작업이 자체 트랜잭션으로 확정한다. 임차인·건물·납부 검증과 요청 형식 같은 관리자 업무
 * 오류는 롤백 뒤 그 오류 코드 이름을 사유로 한 등록 거절로 알리고, 계약서 업무 오류는 그대로 전달해 contract-ocr가 거절로
 * 분류하게 한다. 저장소 장애·잠금 충돌·제약 위반 같은 그 밖의 실패는 그대로 던져 action outbox가 재시도한다.
 */
@Component
@RequiredArgsConstructor
public class AdminContractLegacyAutoRegistrationAdapter implements ContractOcrLegacyAutoRegistrationPort {

    private final AdminContractTenantRegistration adminContractTenantRegistration;

    @Override
    public void register(
            Long userId, UUID jobId, UUID documentId, String idempotencyKey, ContractOcrRegistrationPayload payload) {
        try {
            adminContractTenantRegistration.register(userId, jobId, documentId, idempotencyKey, payload);
        } catch (AdminException exception) {
            throw new ContractOcrRegistrationRejectedException(
                    exception.getErrorCode().name(), exception);
        }
    }
}

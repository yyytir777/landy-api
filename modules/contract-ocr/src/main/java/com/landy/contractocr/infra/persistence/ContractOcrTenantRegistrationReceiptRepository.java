package com.landy.contractocr.infra.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

import com.landy.contractocr.domain.entity.ContractOcrTenantRegistrationReceipt;

/** 문서별 임차인 등록 멱등 영수증을 조회·저장한다. 사용자 앱 등록과 같은 행을 쓴다. */
public interface ContractOcrTenantRegistrationReceiptRepository
        extends Repository<ContractOcrTenantRegistrationReceipt, Long> {

    Optional<ContractOcrTenantRegistrationReceipt> findByUserIdAndDocumentPublicIdAndDeletedAtIsNull(
            Long userId, UUID documentPublicId);

    ContractOcrTenantRegistrationReceipt save(ContractOcrTenantRegistrationReceipt receipt);
}

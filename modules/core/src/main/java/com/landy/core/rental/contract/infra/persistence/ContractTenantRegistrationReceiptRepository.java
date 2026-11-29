package com.landy.core.rental.contract.infra.persistence;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.contract.domain.entity.ContractTenantRegistrationReceipt;

/**
 * document별 tenant registration idempotency receipt를 조회한다.
 */
@Repository
public interface ContractTenantRegistrationReceiptRepository
        extends JpaRepository<ContractTenantRegistrationReceipt, Long> {

    Optional<ContractTenantRegistrationReceipt> findByUserIdAndDocumentPublicIdAndDeletedAtIsNull(
            Long userId, UUID documentPublicId);
}

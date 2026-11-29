package com.landy.core.rental.contract.infra.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.contract.domain.entity.ContractSource;

/**
 * source entity를 source id, document id, job id 기준으로 조회한다.
 */
@Repository
public interface ContractSourceRepository extends JpaRepository<ContractSource, Long> {

    Optional<ContractSource> findBySourcePublicIdAndUserIdAndDeletedAtIsNull(UUID sourcePublicId, Long userId);

    List<ContractSource> findAllByJobPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(UUID jobPublicId);

    List<ContractSource> findAllByDocumentPublicIdAndDeletedAtIsNullOrderBySourceIndexAsc(UUID documentPublicId);
}

package com.landy.core.rental.contact.infra.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.landy.core.rental.contact.domain.entity.ManagementContact;

public interface ManagementContactRepository extends JpaRepository<ManagementContact, Long> {

    List<ManagementContact> findAllByUserIdAndDeletedAtIsNullOrderByNameAscManagementContactIdAsc(Long userId);

    Optional<ManagementContact> findByManagementContactIdAndUserIdAndDeletedAtIsNull(
            Long managementContactId, Long userId);

    Optional<ManagementContact> findByManagementContactIdAndUserId(Long managementContactId, Long userId);
}

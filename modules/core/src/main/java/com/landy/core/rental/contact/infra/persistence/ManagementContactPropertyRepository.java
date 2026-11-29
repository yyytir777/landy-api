package com.landy.core.rental.contact.infra.persistence;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.landy.core.rental.contact.domain.entity.ManagementContactProperty;

public interface ManagementContactPropertyRepository extends JpaRepository<ManagementContactProperty, Long> {

    List<ManagementContactProperty> findAllByManagementContactIdInAndDeletedAtIsNull(
            Collection<Long> managementContactIds);

    List<ManagementContactProperty> findAllByManagementContactIdAndDeletedAtIsNull(Long managementContactId);

    List<ManagementContactProperty> findAllByPropertyIdAndDeletedAtIsNull(Long propertyId);
}

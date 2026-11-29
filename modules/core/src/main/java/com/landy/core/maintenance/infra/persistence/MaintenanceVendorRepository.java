package com.landy.core.maintenance.infra.persistence;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.landy.core.maintenance.domain.entity.MaintenanceVendor;
import com.landy.core.maintenance.domain.type.MaintenanceVendorStatus;

public interface MaintenanceVendorRepository extends JpaRepository<MaintenanceVendor, Long> {

    List<MaintenanceVendor> findByVendorIdInAndStatusAndDeletedAtIsNull(
            Collection<Long> vendorIds, MaintenanceVendorStatus status);
}

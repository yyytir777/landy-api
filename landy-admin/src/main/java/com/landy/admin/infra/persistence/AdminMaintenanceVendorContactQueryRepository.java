package com.landy.admin.infra.persistence;

import java.util.Collection;
import java.util.List;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminMaintenanceVendorContact;

/** 관리자 상세의 업체 연락처 조회다. 이후 비활성·삭제된 업체도 이미 전달한 견적의 연락처를 보여 주도록 거르지 않는다. */
public interface AdminMaintenanceVendorContactQueryRepository extends Repository<AdminMaintenanceVendorContact, Long> {

    List<AdminMaintenanceVendorContact> findByVendorIdIn(Collection<Long> vendorIds);
}

package com.landy.admin.infra.persistence;

import java.util.List;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminManagementContactProperty;

/** 관리자 건물 삭제에서 같은 테이블의 연결을 관리자 소유 매핑으로 조회한다. */
public interface AdminManagementContactPropertyRepository extends Repository<AdminManagementContactProperty, Long> {

    List<AdminManagementContactProperty> findAllByPropertyIdAndDeletedAtIsNull(Long propertyId);
}

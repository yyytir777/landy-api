package com.landy.admin.infra.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminMaintenanceRequestOperation;

/** 관리자 목록의 동적 조건 검색과 개수 조회만 노출한다. 조건은 관리자 조회 단계에서 구성한다. */
public interface AdminMaintenanceRequestQueryRepository extends Repository<AdminMaintenanceRequestOperation, Long> {

    /** 관리자 조건에 일치하는 요청을 지정한 정렬과 페이지로 조회한다. */
    Page<AdminMaintenanceRequestOperation> findAll(
            Specification<AdminMaintenanceRequestOperation> specification, Pageable pageable);

    /** offset 범위를 넘는 목록 요청에도 같은 조건의 전체 개수를 제공한다. */
    long count(Specification<AdminMaintenanceRequestOperation> specification);
}

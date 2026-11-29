package com.landy.admin.infra.persistence;

import java.util.Optional;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminUsageAllowance;

/** 관리자 정산이 같은 사용자 행 잠금 아래 읽는 사용량 저장소다. */
public interface AdminUsageAllowanceRepository extends Repository<AdminUsageAllowance, Long> {

    Optional<AdminUsageAllowance> findByUserId(Long userId);
}

package com.landy.core.usage.infra.persistence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.landy.core.usage.domain.entity.UsageAllowance;

public interface UsageAllowanceRepository extends JpaRepository<UsageAllowance, Long> {

    Optional<UsageAllowance> findByUserId(Long userId);
}

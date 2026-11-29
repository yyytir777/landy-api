package com.landy.core.rental.contract.infra.persistence;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.contract.domain.entity.ContractCapacityGate;

@Repository
public interface ContractCapacityGateRepository extends JpaRepository<ContractCapacityGate, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select gate from ContractCapacityGate gate where gate.capacityGateId = :id")
    Optional<ContractCapacityGate> findForUpdate(@Param("id") Long id);
}

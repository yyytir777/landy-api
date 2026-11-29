package com.landy.contractocr.infra.persistence;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.contractocr.domain.entity.ContractOcrCapacityGate;

/** 계약서 접수량 검사를 직렬화하는 단일 행을 사용자 접수와 같은 PESSIMISTIC_WRITE로 잠근다. */
public interface ContractOcrCapacityGateRepository extends Repository<ContractOcrCapacityGate, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select gate from ContractOcrCapacityGate gate where gate.capacityGateId = :id")
    Optional<ContractOcrCapacityGate> findForUpdate(@Param("id") Long id);
}

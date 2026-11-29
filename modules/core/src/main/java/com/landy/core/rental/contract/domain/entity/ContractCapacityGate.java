package com.landy.core.rental.contract.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;

/**
 * 계약서 접수량 검사를 직렬화하기 위한 singleton lock row다.
 */
@Entity
@Table(name = "contract_capacity_gate")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractCapacityGate extends BaseEntity {

    public static final long SINGLETON_ID = 1L;

    @Id
    @Column(name = "capacity_gate_id")
    private Long capacityGateId;

    @Version
    @Column(name = "row_version", nullable = false)
    private Long rowVersion;
}

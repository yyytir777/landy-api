package com.landy.contractocr.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.contractocr.global.entity.ContractOcrBaseEntity;

/**
 * 계약서 접수량 검사를 직렬화하는 단일 잠금 행이다. 사용자 접수와 같은 행을 같은 순서로 잠가 전역 검수 한도를 함께 지킨다.
 * 행은 마이그레이션이 만들고 갱신하지 않는다.
 */
@Entity(name = "ContractOcrCapacityGate")
@Table(name = "contract_capacity_gate")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContractOcrCapacityGate extends ContractOcrBaseEntity {

    public static final long SINGLETON_ID = 1L;

    @Id
    @Column(name = "capacity_gate_id")
    private Long capacityGateId;

    @Version
    @Column(name = "row_version", nullable = false)
    private Long rowVersion;
}

package com.landy.contractocr.infra.persistence;

import java.util.Optional;

import org.springframework.data.repository.Repository;

import com.landy.contractocr.domain.entity.ContractOcrAnalysisOwner;

/** 사용자별 분석 표식을 문서 잠금 트랜잭션에서 기록한다. */
public interface ContractOcrAnalysisOwnerRepository extends Repository<ContractOcrAnalysisOwner, Long> {

    Optional<ContractOcrAnalysisOwner> findById(Long userId);

    ContractOcrAnalysisOwner saveAndFlush(ContractOcrAnalysisOwner owner);
}

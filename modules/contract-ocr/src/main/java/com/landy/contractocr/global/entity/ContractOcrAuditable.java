package com.landy.contractocr.global.entity;

import java.time.LocalDateTime;

/**
 * {@link ContractOcrAuditingEntityListener}가 저장·갱신 직전에 감사 시각을 전달하는 contract-ocr 엔티티다.
 *
 * <p>{@link ContractOcrBaseEntity}를 상속하는 엔티티는 따로 구현하지 않는다. 같은 테이블의 일부 컬럼만 매핑해 기반 엔티티의
 * 컬럼 정의를 쓸 수 없는 엔티티만 자기 시각 필드에 맞게 구현한다.
 */
public interface ContractOcrAuditable {

    /** 처음 저장하기 직전의 contract-ocr Clock 시각이다. */
    void auditPersist(LocalDateTime now);

    /** 변경을 반영하기 직전의 contract-ocr Clock 시각이다. */
    void auditUpdate(LocalDateTime now);
}

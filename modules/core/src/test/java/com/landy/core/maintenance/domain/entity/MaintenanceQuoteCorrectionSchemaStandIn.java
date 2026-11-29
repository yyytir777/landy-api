package com.landy.core.maintenance.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.landy.core.global.entity.BaseEntity;

/**
 * 엔티티로 스키마를 만드는 core H2 테스트에 Flyway의 maintenance_quote_corrections 테이블을 둔다. 정정 이력은 landy-admin이
 * 매핑·기록하지만 회원 탈퇴 정리는 core가 SQL로 soft delete하므로 core 테스트 스키마에도 그 컬럼이 있어야 한다.
 *
 * <p>테스트 소스에만 있는 매핑이며 운영 코드는 이 타입을 쓰지 않는다. PostgreSQL validate 테스트에서도 Flyway 정의와 맞도록
 * 탈퇴 정리가 쓰는 컬럼만 같은 이름·타입으로 매핑한다.
 */
@Entity(name = "MaintenanceQuoteCorrectionSchemaStandIn")
@Table(name = "maintenance_quote_corrections")
class MaintenanceQuoteCorrectionSchemaStandIn extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "correction_id")
    private Long correctionId;

    @Column(name = "request_id", nullable = false)
    private Long requestId;

    @Column(name = "quote_id", nullable = false)
    private Long quoteId;

    @Column(name = "revision", nullable = false)
    private int revision;

    protected MaintenanceQuoteCorrectionSchemaStandIn() {}
}

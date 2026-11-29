package com.landy.admin.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 관리자 상세가 업체 전달에 쓰는 maintenance_vendors의 연락처다. 공개 업체 조회는 연락처를 노출하지 않으므로 core 업체
 * 매핑에는 두지 않는다. 업체 원장은 운영자가 DB에 일괄 적재하며 이 매핑은 읽기만 한다.
 */
@Entity(name = "AdminMaintenanceVendorContact")
@Table(name = "maintenance_vendors")
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminMaintenanceVendorContact {

    // 관리자는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 core 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "vendor_id")
    private Long vendorId;

    // 수집 업체의 미확인 전화번호는 NULL로 보존한다.
    @Column(name = "phone", length = 50, insertable = false, updatable = false)
    private String phone;
}

package com.landy.admin.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.global.entity.AdminBaseEntity;

/** 관리자 건물 삭제가 정리하는 개인 연락처의 건물 연결이며 연락처 본문은 변경하지 않는다. */
@Entity(name = "AdminManagementContactProperty")
@Table(name = "management_contact_properties")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminManagementContactProperty extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "management_contact_property_id")
    private Long managementContactPropertyId;

    @Column(name = "management_contact_id", nullable = false, insertable = false, updatable = false)
    private Long managementContactId;

    @Column(name = "property_id", nullable = false, insertable = false, updatable = false)
    private Long propertyId;
}

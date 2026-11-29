package com.landy.core.rental.contact.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;

@Entity
@Table(name = "management_contact_properties")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ManagementContactProperty extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "management_contact_property_id")
    private Long managementContactPropertyId;

    @Column(name = "management_contact_id", nullable = false)
    private Long managementContactId;

    @Column(name = "property_id", nullable = false)
    private Long propertyId;

    public static ManagementContactProperty create(Long managementContactId, Long propertyId) {
        ManagementContactProperty link = new ManagementContactProperty();
        link.managementContactId = managementContactId;
        link.propertyId = propertyId;
        return link;
    }
}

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
import com.landy.core.rental.contact.domain.vo.ManagementContactDetails;

@Entity
@Table(name = "management_contacts")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ManagementContact extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "management_contact_id")
    private Long managementContactId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "phone", nullable = false, length = 16)
    private String phone;

    @Column(name = "service_label", length = 40)
    private String serviceLabel;

    @Column(name = "memo", length = 1000)
    private String memo;

    public static ManagementContact create(Long userId, ManagementContactDetails details) {
        ManagementContact contact = new ManagementContact();
        contact.userId = userId;
        contact.update(details);
        return contact;
    }

    public void update(ManagementContactDetails details) {
        this.name = details.name();
        this.phone = details.phone();
        this.serviceLabel = details.serviceLabel();
        this.memo = details.memo();
    }
}

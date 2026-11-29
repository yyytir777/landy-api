package com.landy.core.rental.property.domain.entity;

import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;

/** 용도 구분 없이 호실·상가·월주차·기타 계약을 묶는 임대인 소유 건물이다. */
@Entity
@Table(name = "properties")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Property extends BaseEntity {

    public static final String INITIAL_PROPERTY_NAME = "내 건물";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "property_id")
    private Long propertyId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "address")
    private String address;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @Builder
    private Property(final Long userId, final String name, final String address) {
        this.userId = userId;
        this.name = name;
        replaceAddress(address);
    }

    /** 유저가 VERIFIED로 전환될 때 생성되는 최초 건물. 활성 건물 최소 1개는 서비스의 마지막 건물 삭제 금지로 보장된다. */
    public static Property createInitial(Long userId) {
        return create(userId, INITIAL_PROPERTY_NAME, null);
    }

    public static Property create(Long userId, String name, String address) {
        return Property.builder().userId(userId).name(name).address(address).build();
    }

    public void update(String name, String address) {
        this.name = name;
        if (address != null) {
            replaceAddress(address);
        }
    }

    /** 주소를 비우는 요청과 공백 입력은 주소 없음으로 저장한다. */
    public void replaceAddress(String address) {
        String normalized = address == null || address.isBlank() ? null : address.strip();
        if (!Objects.equals(this.address, normalized)) {
            this.latitude = null;
            this.longitude = null;
        }
        this.address = normalized;
    }
}

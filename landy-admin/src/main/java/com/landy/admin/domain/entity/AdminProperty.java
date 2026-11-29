package com.landy.admin.domain.entity;

import java.util.Objects;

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

/**
 * 관리자가 조회·수정·삭제하는 properties 행이다. 계약서 검수에서 사용자 대신 건물을 만들 수 있으며 기존 건물의 소유자는 바꾸지 않는다.
 *
 * <p>계약서 검수의 생성, 이름·주소 수정과 soft delete에 쓰며 바뀐 컬럼만 갱신한다. 같은 테이블을 매핑하는 core 엔티티와 테스트 H2 스키마(create-drop)를
 * 함께 만들고 운영은 스키마를 검증만 하므로 컬럼 정의는 core 매핑과 같게 둔다.
 */
@Entity(name = "AdminProperty")
@Table(name = "properties")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminProperty extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "property_id")
    private Long propertyId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "address")
    private String address;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    public static AdminProperty create(Long userId, String name, String address) {
        AdminProperty property = new AdminProperty();
        property.userId = userId;
        property.name = name;
        property.address = normalizeAddress(address);
        return property;
    }

    /** 관리자가 확인한 전체 건물 정보를 반영한다. null 주소는 지운다. */
    public void replaceInfo(String name, String address) {
        this.name = name;
        changeAddress(address);
    }

    /** 이름은 항상 바꾸고 주소는 전달된 경우에만 바꾼다. 빈 주소는 지우고 실제 주소가 바뀌면 이전 좌표도 지운다. */
    public void update(String name, String address) {
        this.name = name;
        if (address != null) {
            changeAddress(address);
        }
    }

    private void changeAddress(String address) {
        String normalizedAddress = normalizeAddress(address);
        if (!Objects.equals(this.address, normalizedAddress)) {
            this.latitude = null;
            this.longitude = null;
        }
        this.address = normalizedAddress;
    }

    private static String normalizeAddress(String address) {
        return address == null || address.isBlank() ? null : address.strip();
    }
}

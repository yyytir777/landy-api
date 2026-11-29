package com.landy.core.rental.room.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 건물에 속한 호실. 임차인 없이도 존재할 수 있으며(공실), 임차인은 시간축으로 이 호실을 참조한다.
 *
 * <p>같은 건물의 활성 호실 이름 유일성은 partial unique index(ux_rooms_property_name_active)로 강제된다.
 */
@Entity
@Table(name = "rooms")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Room extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "room_id")
    private Long roomId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "property_id", nullable = false)
    private Long propertyId;

    @Column(name = "name")
    private String name;

    @Builder
    private Room(final Long userId, final Long propertyId, final String name) {
        this.userId = userId;
        this.propertyId = propertyId;
        this.name = name;
    }

    public void rename(String name) {
        if (isParkingRoom()) {
            if (!"주차".equals(name)) {
                throw BusinessException.of(ErrorCode.TENANT_PARKING_INVALID);
            }
            return;
        }
        this.name = name;
    }

    /** 무기명 Room은 월주차 등록 시 서버가 생성하며, 실제 주차면 재고를 뜻하지 않는다. */
    public static Room forParking(Long userId, Long propertyId) {
        return Room.builder().userId(userId).propertyId(propertyId).build();
    }

    public boolean isParkingRoom() {
        return name == null;
    }

    public String getDisplayName() {
        return isParkingRoom() ? "주차" : name;
    }

    public void moveParkingToProperty(Long propertyId) {
        if (!isParkingRoom()) {
            throw BusinessException.of(ErrorCode.TENANT_PARKING_INVALID);
        }
        this.propertyId = propertyId;
    }
}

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

/**
 * 관리자가 읽고 정리하는 rooms 행이다. 임차인 등록이 만드는 월주차 전용 호실만 이 엔티티로 저장하고, 이름 있는 호실은 같은 건물·이름의
 * 활성 행을 재사용하는 upsert로 만든다(사용자 경로와 같은 경합 흡수).
 *
 * <p>같은 건물의 활성 호실 이름 유일성은 partial unique index({@code ux_rooms_property_name_active})가 강제한다. 이름이 없는 호실은
 * 월주차 계약마다 하나씩 만드는 무기명 호실이며 화면에는 "주차"로 보인다. 컬럼 정의는 core 매핑과 같게 둔다.
 */
@Entity(name = "AdminRoom")
@Table(name = "rooms")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminRoom extends AdminBaseEntity {

    private static final String PARKING_DISPLAY_NAME = "주차";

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

    private AdminRoom(final Long userId, final Long propertyId, final String name) {
        this.userId = userId;
        this.propertyId = propertyId;
        this.name = name;
    }

    /** 무기명 호실은 월주차 등록 시 서버가 생성하며, 실제 주차면 재고를 뜻하지 않는다. */
    public static AdminRoom forParking(Long userId, Long propertyId) {
        return new AdminRoom(userId, propertyId, null);
    }

    public boolean isParkingRoom() {
        return name == null;
    }

    /** 화면과 응답의 호실 표시명이다. 무기명 월주차 호실은 "주차"다. */
    public String getDisplayName() {
        return isParkingRoom() ? PARKING_DISPLAY_NAME : name;
    }
}

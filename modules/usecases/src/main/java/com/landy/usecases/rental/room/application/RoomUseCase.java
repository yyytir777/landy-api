package com.landy.usecases.rental.room.application;

import java.time.LocalDate;

import com.landy.usecases.rental.room.application.dto.CreateRoomCommand;
import com.landy.usecases.rental.room.application.dto.RoomListResponse;
import com.landy.usecases.rental.room.application.dto.RoomResponse;
import com.landy.usecases.rental.room.application.dto.RoomTenantListResponse;
import com.landy.usecases.rental.room.application.dto.UpdateRoomCommand;

/** 본인 건물 호실의 조회·등록·수정·삭제와 임차 이력 조회를 제공하는 공개 계약이다. */
public interface RoomUseCase {

    /** 본인 건물의 호실과 현재 임차인 정보를 함께 조회하도록 위임해 호실 목록 화면에 필요한 결과를 제공한다. */
    RoomListResponse getRooms(Long userId, Long propertyId);

    /** 사용자가 접근할 수 있는 호실의 상세 정보 조회를 위임한다. */
    RoomResponse getRoom(Long userId, Long roomId);

    /** 지정 기준일로 현재·예정·과거 계약을 구분한 호실 임차인 목록을 조회하도록 위임한다. */
    RoomTenantListResponse getRoomTenants(Long userId, Long roomId, LocalDate asOfDate);

    /** 소유 건물에 새 호실을 만들도록 요청하고 후속 등록에 사용할 호실 ID를 반환한다. */
    Long createRoom(Long userId, Long propertyId, CreateRoomCommand command);

    /** 호실 이름 중복과 소유권 검증이 필요한 수정 작업을 공통 구현에 위임한다. */
    RoomResponse updateRoom(Long userId, Long roomId, UpdateRoomCommand command);

    /** 계약 연결 등 삭제 조건을 확인하고 호실의 관련 데이터를 정리하는 작업에 위임한다. */
    void deleteRoom(Long userId, Long roomId);
}

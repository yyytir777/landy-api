package com.landy.usecases.rental.room.application.dto;

/** parkingRoom은 재고/공실 집계에서 제외할 월주차 전용 Room을 구분한다. */
public record RoomResponse(
        Long roomId, Long propertyId, String name, RoomCurrentTenantResponse currentTenant, boolean parkingRoom) {

    public static RoomResponse of(
            Long roomId, Long propertyId, String name, RoomCurrentTenantResponse currentTenant, boolean parkingRoom) {
        return new RoomResponse(roomId, propertyId, name, currentTenant, parkingRoom);
    }
}

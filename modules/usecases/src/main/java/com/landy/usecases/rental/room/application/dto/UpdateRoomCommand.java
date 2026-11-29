package com.landy.usecases.rental.room.application.dto;

/** 공용 호실 수정 입력이다. 이름 정규화와 중복 정책은 RoomService가 수행한다. */
public record UpdateRoomCommand(String name) {}

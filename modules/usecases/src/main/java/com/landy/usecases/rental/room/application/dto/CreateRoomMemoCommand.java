package com.landy.usecases.rental.room.application.dto;

/** 호실 메모를 만들며 선택한 임차인의 작성 시점 정보를 연결한다. */
public record CreateRoomMemoCommand(String content, Long tenantId) {}

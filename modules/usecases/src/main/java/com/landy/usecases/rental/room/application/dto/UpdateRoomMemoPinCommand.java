package com.landy.usecases.rental.room.application.dto;

/** 호실 메모의 고정 여부를 변경할 입력이다. */
public record UpdateRoomMemoPinCommand(Boolean pinned) {}

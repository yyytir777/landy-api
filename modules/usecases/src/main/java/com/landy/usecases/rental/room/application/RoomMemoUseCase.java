package com.landy.usecases.rental.room.application;

import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.rental.room.application.dto.CreateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.RoomMemoListResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoPinResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoResponse;
import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoPinCommand;

/** 본인 호실 메모의 조회·작성·수정·고정·삭제를 제공하는 공개 계약이다. */
public interface RoomMemoUseCase {

    /** 사용자가 접근할 수 있는 호실의 메모 목록을 공용 페이징 입력으로 조회하도록 위임한다. */
    RoomMemoListResponse getMemos(Long userId, Long roomId, PageQuery pageQuery);

    /** 호실과 선택적 임차인 연결 검증을 거쳐 메모를 생성하고 새 메모 ID를 반환하는 트랜잭션 진입점이다. */
    Long createMemo(Long userId, Long roomId, CreateRoomMemoCommand command);

    /** 경로의 호실·메모와 사용자 권한을 함께 확인하는 구현 작업에 메모 내용 변경을 위임한다. */
    RoomMemoResponse updateMemo(Long userId, Long roomId, Long roomMemoId, UpdateRoomMemoCommand command);

    /** 다른 내용을 바꾸지 않고 메모 고정 여부만 변경하는 유스케이스를 제공한다. */
    RoomMemoPinResponse updateMemoPin(Long userId, Long roomId, Long roomMemoId, UpdateRoomMemoPinCommand command);

    /** 본인 호실의 메모를 이력 보존 방식으로 삭제하도록 위임한다. */
    void deleteMemo(Long userId, Long roomId, Long roomMemoId);
}

package com.landy.apis.rental.room.presentation;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;

import com.landy.apis.rental.room.presentation.dto.CreateRoomMemoRequest;
import com.landy.apis.rental.room.presentation.dto.RoomMemoHttpResponse;
import com.landy.apis.rental.room.presentation.dto.RoomMemoListHttpResponse;
import com.landy.apis.rental.room.presentation.dto.UpdateRoomMemoPinRequest;
import com.landy.apis.rental.room.presentation.dto.UpdateRoomMemoRequest;
import com.landy.usecases.rental.room.application.RoomMemoUseCase;
import com.landy.usecases.rental.room.application.dto.CreateRoomMemoResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoListResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoPinResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoResponse;
import com.landy.web.auth.presentation.Auth;
import com.landy.web.global.presentation.paging.Pagination;
import com.landy.web.global.presentation.paging.PaginationRequest;

/** 메모는 호실 밖에서 조회할 일이 없는 순수 종속 리소스라 호실 하위 경로에 중첩한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/rooms/{roomId}/memos")
public class RoomMemoController {

    private final RoomMemoUseCase roomMemoUseCase;

    @GetMapping
    public ResponseEntity<RoomMemoListHttpResponse> getMemos(
            @Auth Long userId,
            @PathVariable Long roomId,
            @Parameter(hidden = true) @Pagination PaginationRequest pagination) {
        RoomMemoListResponse response = roomMemoUseCase.getMemos(userId, roomId, pagination.toQuery());
        return ResponseEntity.status(HttpStatus.OK).body(RoomMemoListHttpResponse.from(response));
    }

    @PostMapping
    public ResponseEntity<CreateRoomMemoResponse> createMemo(
            @Auth Long userId, @PathVariable Long roomId, @Valid @RequestBody CreateRoomMemoRequest request) {
        Long roomMemoId = roomMemoUseCase.createMemo(userId, roomId, request.toCommand());
        CreateRoomMemoResponse createRoomMemoResponse = CreateRoomMemoResponse.of(roomMemoId);
        return ResponseEntity.status(HttpStatus.CREATED).body(createRoomMemoResponse);
    }

    @PatchMapping("/{roomMemoId}")
    public ResponseEntity<RoomMemoHttpResponse> updateMemo(
            @Auth Long userId,
            @PathVariable Long roomId,
            @PathVariable Long roomMemoId,
            @Valid @RequestBody UpdateRoomMemoRequest request) {
        RoomMemoResponse response = roomMemoUseCase.updateMemo(userId, roomId, roomMemoId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(RoomMemoHttpResponse.from(response));
    }

    @PatchMapping("/{roomMemoId}/pin")
    public ResponseEntity<RoomMemoPinResponse> updateMemoPin(
            @Auth Long userId,
            @PathVariable Long roomId,
            @PathVariable Long roomMemoId,
            @Valid @RequestBody UpdateRoomMemoPinRequest request) {
        RoomMemoPinResponse response = roomMemoUseCase.updateMemoPin(userId, roomId, roomMemoId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @DeleteMapping("/{roomMemoId}")
    public ResponseEntity<Void> deleteMemo(
            @Auth Long userId, @PathVariable Long roomId, @PathVariable Long roomMemoId) {
        roomMemoUseCase.deleteMemo(userId, roomId, roomMemoId);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }
}

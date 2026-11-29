package com.landy.apis.rental.room.presentation;

import java.time.LocalDate;

import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;

import com.landy.apis.rental.room.presentation.dto.LegacyRoomTenantListResponse;
import com.landy.apis.rental.room.presentation.dto.RoomRentalContractListResponse;
import com.landy.apis.rental.room.presentation.dto.UpdateRoomRequest;
import com.landy.usecases.rental.room.application.RoomUseCase;
import com.landy.usecases.rental.room.application.dto.RoomResponse;
import com.landy.usecases.rental.room.application.dto.RoomTenantListResponse;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/rooms")
public class RoomController {

    private final RoomUseCase roomUseCase;

    @GetMapping("/{roomId}")
    public ResponseEntity<RoomResponse> getRoom(@Auth Long userId, @PathVariable Long roomId) {
        RoomResponse response = roomUseCase.getRoom(userId, roomId);
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    /** @deprecated 대체 경로 /v1/rooms/{roomId}/rental-contracts를 사용한다. */
    @Deprecated(forRemoval = true)
    @Operation(deprecated = true, description = "대체 경로: /v1/rooms/{roomId}/rental-contracts")
    @GetMapping("/{roomId}/tenants")
    public ResponseEntity<LegacyRoomTenantListResponse> getRoomTenants(
            @Auth Long userId,
            @PathVariable Long roomId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOfDate) {
        RoomTenantListResponse response = roomUseCase.getRoomTenants(userId, roomId, asOfDate);
        return ResponseEntity.status(HttpStatus.OK).body(LegacyRoomTenantListResponse.from(response));
    }

    @GetMapping("/{roomId}/rental-contracts")
    public ResponseEntity<RoomRentalContractListResponse> getRoomRentalContracts(
            @Auth Long userId,
            @PathVariable Long roomId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOfDate) {
        RoomTenantListResponse response = roomUseCase.getRoomTenants(userId, roomId, asOfDate);
        return ResponseEntity.status(HttpStatus.OK).body(RoomRentalContractListResponse.from(response));
    }

    @PatchMapping("/{roomId}")
    public ResponseEntity<RoomResponse> updateRoom(
            @Auth Long userId, @PathVariable Long roomId, @Valid @RequestBody UpdateRoomRequest request) {
        RoomResponse response = roomUseCase.updateRoom(userId, roomId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @DeleteMapping("/{roomId}")
    public ResponseEntity<Void> deleteRoom(@Auth Long userId, @PathVariable Long roomId) {
        roomUseCase.deleteRoom(userId, roomId);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }
}

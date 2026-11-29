package com.landy.apis.rental.room.presentation;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.apis.rental.room.presentation.dto.CreateRoomRequest;
import com.landy.usecases.rental.room.application.RoomUseCase;
import com.landy.usecases.rental.room.application.dto.CreateRoomResponse;
import com.landy.usecases.rental.room.application.dto.RoomListResponse;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/properties/{propertyId}/rooms")
public class PropertyRoomController {

    private final RoomUseCase roomUseCase;

    @GetMapping
    public ResponseEntity<RoomListResponse> getRooms(@Auth Long userId, @PathVariable Long propertyId) {
        RoomListResponse response = roomUseCase.getRooms(userId, propertyId);
        return ResponseEntity.status(HttpStatus.OK).body(response);
    }

    @PostMapping
    public ResponseEntity<CreateRoomResponse> createRoom(
            @Auth Long userId, @PathVariable Long propertyId, @Valid @RequestBody CreateRoomRequest request) {
        Long roomId = roomUseCase.createRoom(userId, propertyId, request.toCommand());
        CreateRoomResponse createRoomResponse = CreateRoomResponse.of(roomId);
        return ResponseEntity.status(HttpStatus.CREATED).body(createRoomResponse);
    }
}

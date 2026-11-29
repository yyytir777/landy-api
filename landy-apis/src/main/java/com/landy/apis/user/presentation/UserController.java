package com.landy.apis.user.presentation;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.apis.user.presentation.dto.RegisterFcmTokenRequest;
import com.landy.apis.user.presentation.dto.UpdateNotificationRequest;
import com.landy.apis.user.presentation.dto.UserWithdrawalRequest;
import com.landy.usecases.notification.application.device.FcmTokenUseCase;
import com.landy.usecases.user.application.UserUseCase;
import com.landy.usecases.user.application.dto.UserNotificationSettingsResponse;
import com.landy.usecases.user.application.dto.UserResponse;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/me")
public class UserController {

    private final UserUseCase userUseCase;
    private final FcmTokenUseCase fcmTokenUseCase;

    @GetMapping
    public ResponseEntity<UserResponse> getMe(@Auth Long userId) {
        UserResponse userResponse = userUseCase.getMe(userId);
        return ResponseEntity.ok(userResponse);
    }

    @DeleteMapping
    public ResponseEntity<Void> deleteMe(@Auth Long userId) {
        userUseCase.deleteMe(userId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/withdrawal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> withdraw(@Auth Long userId, @Valid @RequestBody UserWithdrawalRequest request) {
        userUseCase.deleteMe(userId, request.toCommand());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/fcm-tokens")
    public ResponseEntity<Void> registerFcmToken(
            @Auth Long userId, @Valid @RequestBody RegisterFcmTokenRequest request) {
        fcmTokenUseCase.registerFcmToken(userId, request.toCommand());
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/onboarding")
    public ResponseEntity<Void> completeOnboarding(@Auth Long userId) {
        userUseCase.completeOnboarding(userId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/notification")
    public ResponseEntity<UserNotificationSettingsResponse> getNotificationSettings(@Auth Long userId) {
        UserNotificationSettingsResponse userNotificationSettingsResponse = userUseCase.getNotificationSettings(userId);
        return ResponseEntity.ok(userNotificationSettingsResponse);
    }

    @PatchMapping("/notification")
    public ResponseEntity<UserNotificationSettingsResponse> updateNotification(
            @Auth Long userId, @Valid @RequestBody UpdateNotificationRequest request) {
        UserNotificationSettingsResponse userNotificationSettingsResponse =
                userUseCase.updateNotificationSettings(userId, request.toCommand());
        return ResponseEntity.status(HttpStatus.OK).body(userNotificationSettingsResponse);
    }
}

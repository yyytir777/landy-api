package com.landy.apis.notification.presentation;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Parameter;
import lombok.RequiredArgsConstructor;

import com.landy.apis.notification.presentation.dto.ReadNotificationsRequest;
import com.landy.usecases.notification.application.NotificationUseCase;
import com.landy.usecases.notification.application.dto.NotificationListResponse;
import com.landy.usecases.notification.application.dto.NotificationResponse;
import com.landy.usecases.notification.application.dto.ReadNotificationsCommand;
import com.landy.usecases.notification.application.dto.UnreadNotificationCountResponse;
import com.landy.web.auth.presentation.Auth;
import com.landy.web.global.presentation.paging.Pagination;
import com.landy.web.global.presentation.paging.PaginationRequest;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/notifications")
public class NotificationController {

    private final NotificationUseCase notificationUseCase;

    @GetMapping
    public ResponseEntity<NotificationListResponse> getNotifications(
            @Auth Long userId, @Parameter(hidden = true) @Pagination PaginationRequest pagination) {
        NotificationListResponse notificationListResponse =
                notificationUseCase.getNotifications(userId, pagination.toQuery());
        return ResponseEntity.ok(notificationListResponse);
    }

    @GetMapping("/{notificationId}")
    public ResponseEntity<NotificationResponse> getNotification(@Auth Long userId, @PathVariable Long notificationId) {
        NotificationResponse notificationResponse = notificationUseCase.getNotification(userId, notificationId);
        return ResponseEntity.ok(notificationResponse);
    }

    @PatchMapping("/{notificationId}/read")
    public ResponseEntity<Void> markNotificationAsRead(@Auth Long userId, @PathVariable Long notificationId) {
        notificationUseCase.markNotificationAsRead(userId, notificationId);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/read")
    public ResponseEntity<Void> markNotificationsAsRead(
            @Auth Long userId, @Valid @RequestBody(required = false) ReadNotificationsRequest request) {
        notificationUseCase.markNotificationsAsRead(
                userId, request == null ? ReadNotificationsCommand.all() : request.toCommand());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{notificationId}")
    public ResponseEntity<Void> deleteNotification(@Auth Long userId, @PathVariable Long notificationId) {
        notificationUseCase.deleteNotification(userId, notificationId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/unread-count")
    public ResponseEntity<UnreadNotificationCountResponse> getUnreadNotificationCount(@Auth Long userId) {
        UnreadNotificationCountResponse unreadNotificationCountResponse =
                notificationUseCase.getUnreadNotificationCount(userId);
        return ResponseEntity.ok(unreadNotificationCountResponse);
    }
}

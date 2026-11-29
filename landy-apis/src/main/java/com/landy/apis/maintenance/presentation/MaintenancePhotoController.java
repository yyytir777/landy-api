package com.landy.apis.maintenance.presentation;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.apis.maintenance.presentation.dto.MaintenancePhotoUploadRequest;
import com.landy.usecases.maintenance.application.MaintenancePhotoUseCase;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoUploadResponse;
import com.landy.usecases.maintenance.application.dto.MaintenancePhotoViewResponse;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/maintenance-requests/{requestId}/photos")
public class MaintenancePhotoController {

    private final MaintenancePhotoUseCase maintenancePhotoUseCase;

    @PostMapping("/upload-url")
    public ResponseEntity<MaintenancePhotoUploadResponse> uploadUrl(
            @Auth Long userId, @PathVariable Long requestId, @Valid @RequestBody MaintenancePhotoUploadRequest body) {
        MaintenancePhotoUploadResponse maintenancePhotoUploadResponse =
                maintenancePhotoUseCase.issueUpload(userId, requestId, body.toCommand());
        return ResponseEntity.status(201).body(maintenancePhotoUploadResponse);
    }

    @PostMapping("/{photoId}/complete")
    public MaintenancePhotoResponse complete(
            @Auth Long userId, @PathVariable Long requestId, @PathVariable Long photoId) {
        return maintenancePhotoUseCase.complete(userId, requestId, photoId);
    }

    @DeleteMapping("/{photoId}")
    public ResponseEntity<Void> delete(@Auth Long userId, @PathVariable Long requestId, @PathVariable Long photoId) {
        maintenancePhotoUseCase.delete(userId, requestId, photoId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{photoId}/view-url")
    public MaintenancePhotoViewResponse view(
            @Auth Long userId, @PathVariable Long requestId, @PathVariable Long photoId) {
        return maintenancePhotoUseCase.viewUrl(userId, requestId, photoId);
    }
}

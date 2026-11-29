package com.landy.admin.presentation;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminMaintenancePhotoViewResponse;
import com.landy.admin.domain.entity.AdminMaintenancePhoto;
import com.landy.admin.implementation.AdminMaintenancePhotoReader;
import com.landy.admin.implementation.AdminMaintenancePhotoViewLinkIssuer;

/** 사진 확인은 읽기 트랜잭션에서 끝내고, 저장소 URL 발급은 DB 트랜잭션 밖에서 관리자 발급 단계로 수행한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/maintenance-requests/{requestId}/photos")
public class AdminMaintenancePhotoController {

    private final AdminMaintenancePhotoReader adminMaintenancePhotoReader;
    private final AdminMaintenancePhotoViewLinkIssuer adminMaintenancePhotoViewLinkIssuer;

    @GetMapping("/{photoId}/view-url")
    public AdminMaintenancePhotoViewResponse view(@PathVariable Long requestId, @PathVariable Long photoId) {
        AdminMaintenancePhoto photo = adminMaintenancePhotoReader.findViewable(requestId, photoId);
        return adminMaintenancePhotoViewLinkIssuer.signedView(photo);
    }
}

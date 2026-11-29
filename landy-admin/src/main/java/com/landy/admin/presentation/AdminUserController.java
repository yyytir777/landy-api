package com.landy.admin.presentation;

import jakarta.validation.Valid;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.AdminPropertyService;
import com.landy.admin.application.AdminUserService;
import com.landy.admin.application.dto.AdminImpersonationTokenResponse;
import com.landy.admin.application.dto.AdminUserDetail;
import com.landy.admin.application.dto.AdminUserFcmTokenListResponse;
import com.landy.admin.application.dto.AdminUserListResponse;
import com.landy.admin.application.dto.AdminUserPropertyListResponse;
import com.landy.admin.application.dto.AdminUserTenantListResponse;
import com.landy.admin.application.readmodel.AdminContractStatus;
import com.landy.admin.application.readmodel.AdminTenantSearchFilter;
import com.landy.admin.application.readmodel.AdminUserAccountState;
import com.landy.admin.domain.type.AdminContractType;
import com.landy.admin.domain.type.AdminOAuthProvider;
import com.landy.admin.domain.type.AdminPlatform;
import com.landy.admin.domain.type.AdminUserStatus;
import com.landy.admin.domain.type.UserRole;
import com.landy.admin.global.auth.AdminUserId;
import com.landy.admin.presentation.dto.AdminUpdateAlimtalkEnabledRequest;
import com.landy.admin.presentation.dto.AdminUpdateNotifySettingsRequest;
import com.landy.admin.presentation.dto.AdminUpdateUserRoleRequest;
import com.landy.admin.presentation.dto.AdminUserTenantListHttpResponse;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/users")
public class AdminUserController {

    private final AdminUserService adminUserService;
    private final AdminPropertyService adminPropertyService;

    @GetMapping
    public ResponseEntity<AdminUserListResponse> getUsers(
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) AdminOAuthProvider provider,
            @RequestParam(required = false) AdminUserStatus status,
            @RequestParam(required = false) UserRole role,
            @RequestParam(defaultValue = "ACTIVE") AdminUserAccountState accountState,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminUserListResponse userListResponse =
                adminUserService.getUsers(userId, keyword, provider, status, role, accountState, pageable);
        return ResponseEntity.ok(userListResponse);
    }

    @GetMapping("/{id}")
    public ResponseEntity<AdminUserDetail> getUserDetail(@PathVariable Long id) {
        AdminUserDetail userDetail = adminUserService.getUserDetail(id);
        return ResponseEntity.ok(userDetail);
    }

    @GetMapping("/{id}/tenants")
    public ResponseEntity<AdminUserTenantListHttpResponse> getUserTenants(
            @PathVariable Long id,
            @RequestParam(required = false) Long tenantId,
            @RequestParam(required = false) Long propertyId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) AdminContractType contractType,
            @RequestParam(required = false) AdminContractStatus contractStatus,
            @RequestParam(required = false) Boolean notifyEnabled,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminUserTenantListResponse userTenantListResponse = adminUserService.getUserTenants(
                id,
                new AdminTenantSearchFilter(
                        id, tenantId, propertyId, keyword, contractType, contractStatus, notifyEnabled, null, null),
                pageable);
        return ResponseEntity.ok(AdminUserTenantListHttpResponse.from(userTenantListResponse));
    }

    @GetMapping("/{id}/fcm-tokens")
    public ResponseEntity<AdminUserFcmTokenListResponse> getUserFcmTokens(
            @PathVariable Long id,
            @RequestParam(required = false) Long fcmTokenId,
            @RequestParam(required = false) AdminPlatform platform,
            @RequestParam(required = false) Boolean silentWakeupSubscribed,
            @ParameterObject @PageableDefault(size = 20) Pageable pageable) {
        AdminUserFcmTokenListResponse userFcmTokenListResponse =
                adminUserService.getUserFcmTokens(id, fcmTokenId, platform, silentWakeupSubscribed, pageable);
        return ResponseEntity.ok(userFcmTokenListResponse);
    }

    @GetMapping("/{id}/properties")
    public ResponseEntity<AdminUserPropertyListResponse> getUserProperties(@PathVariable Long id) {
        AdminUserPropertyListResponse userPropertyListResponse = adminPropertyService.getUserProperties(id);
        return ResponseEntity.ok(userPropertyListResponse);
    }

    @PatchMapping("/{id}/role")
    public ResponseEntity<Void> updateUserRole(
            @PathVariable Long id, @RequestBody @Valid AdminUpdateUserRoleRequest request, @AdminUserId Long adminId) {
        adminUserService.updateUserRole(adminId, id, request.toCommand());
        return ResponseEntity.ok().build();
    }

    @PatchMapping("/{id}/alimtalk")
    public ResponseEntity<Void> updateAlimtalkEnabled(
            @PathVariable Long id, @RequestBody @Valid AdminUpdateAlimtalkEnabledRequest request) {
        adminUserService.updateAlimtalkEnabled(id, request.toCommand());
        return ResponseEntity.ok().build();
    }

    @PatchMapping("/{id}/notify-settings")
    public ResponseEntity<Void> updateNotifySettings(
            @PathVariable Long id, @RequestBody @Valid AdminUpdateNotifySettingsRequest request) {
        adminUserService.updateNotifySettings(id, request.toCommand());
        return ResponseEntity.ok().build();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteUser(@PathVariable Long id, @AdminUserId Long adminId) {
        adminUserService.deleteUser(adminId, id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/impersonation-tokens")
    public ResponseEntity<AdminImpersonationTokenResponse> issueImpersonationTokens(
            @PathVariable Long id, @AdminUserId Long adminId) {
        AdminImpersonationTokenResponse impersonationTokenResponse =
                adminUserService.issueImpersonationTokens(adminId, id);
        return ResponseEntity.ok(impersonationTokenResponse);
    }
}

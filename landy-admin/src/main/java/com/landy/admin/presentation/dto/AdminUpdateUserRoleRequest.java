package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.NotNull;

import com.landy.admin.application.dto.AdminUpdateUserRoleCommand;
import com.landy.admin.domain.type.UserRole;

public record AdminUpdateUserRoleRequest(@NotNull UserRole role) {

    public AdminUpdateUserRoleCommand toCommand() {
        return new AdminUpdateUserRoleCommand(role);
    }
}

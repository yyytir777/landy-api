package com.landy.admin.presentation.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.landy.admin.application.dto.AdminRejectContractDocumentCommand;

public record AdminRejectContractDocumentRequest(
        @NotNull AdminContractDocumentRejectionReason reason,
        Boolean notifyUser,
        @Size(max = 255) String notificationMessage) {

    public AdminRejectContractDocumentRequest {
        notificationMessage =
                !Boolean.FALSE.equals(notifyUser) && notificationMessage != null && !notificationMessage.isBlank()
                        ? notificationMessage.strip()
                        : null;
    }

    public AdminRejectContractDocumentCommand toCommand() {
        return new AdminRejectContractDocumentCommand(
                reason.name(), !Boolean.FALSE.equals(notifyUser), notificationMessage);
    }
}

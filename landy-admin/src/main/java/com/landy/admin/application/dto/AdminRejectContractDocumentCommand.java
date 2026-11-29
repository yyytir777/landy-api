package com.landy.admin.application.dto;

public record AdminRejectContractDocumentCommand(String reason, boolean notifyUser, String notificationMessage) {

    public AdminRejectContractDocumentCommand {
        notificationMessage = notifyUser && notificationMessage != null && !notificationMessage.isBlank()
                ? notificationMessage.strip()
                : null;
    }

    public AdminRejectContractDocumentCommand(String reason, boolean notifyUser) {
        this(reason, notifyUser, null);
    }
}

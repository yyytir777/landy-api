package com.landy.admin.application.dto;

public record AdminFcmSendResponse(String messageId) {

    public static AdminFcmSendResponse of(String messageId) {
        return new AdminFcmSendResponse(messageId);
    }
}

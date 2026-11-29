package com.landy.admin.application.dto;

import java.util.Map;

public record AdminFcmSilentPushSendCommand(Map<String, String> data) {}

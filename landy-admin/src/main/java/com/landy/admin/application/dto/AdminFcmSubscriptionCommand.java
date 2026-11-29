package com.landy.admin.application.dto;

import java.util.List;

public record AdminFcmSubscriptionCommand(List<String> tokens) {}

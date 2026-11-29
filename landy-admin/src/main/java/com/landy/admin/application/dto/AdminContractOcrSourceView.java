package com.landy.admin.application.dto;

import java.time.Instant;

public record AdminContractOcrSourceView(
        String sourceId, int sourceIndex, String contentType, String url, Instant expiresAt) {}

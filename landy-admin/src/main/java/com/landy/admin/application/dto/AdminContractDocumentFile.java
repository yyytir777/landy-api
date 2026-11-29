package com.landy.admin.application.dto;

import java.time.Instant;

public record AdminContractDocumentFile(
        String fileId, int fileIndex, String contentType, String url, Instant expiresAt) {}

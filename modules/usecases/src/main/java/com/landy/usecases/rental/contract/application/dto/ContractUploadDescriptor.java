package com.landy.usecases.rental.contract.application.dto;

import java.net.URI;
import java.time.Instant;
import java.util.Map;

/** S3 직접 PUT 업로드 URL과 함께 보낼 서명된 헤더를 제공한다. */
public record ContractUploadDescriptor(String method, URI url, Instant expiresAt, Map<String, String> headers) {

    public ContractUploadDescriptor {
        headers = Map.copyOf(headers);
    }

    public static ContractUploadDescriptor ofPut(URI url, Map<String, String> headers, Instant expiresAt) {
        return new ContractUploadDescriptor("PUT", url, expiresAt, headers);
    }
}

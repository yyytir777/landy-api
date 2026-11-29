package com.landy.admin.infra.s3;

import java.time.Instant;

/** 관리자 원본 열람용 presigned GET URL과 만료 시각이다. */
public record AdminContractPresignedViewUrl(String url, Instant expiresAt) {}

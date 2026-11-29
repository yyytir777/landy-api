package com.landy.contractocr.application.dto;

import java.util.UUID;

import com.landy.contractocr.domain.entity.ContractOcrArtifactReference;

/** 이전 manual worker 결과의 자동 임차인 등록을 재시도하기 위한 action outbox payload다. */
public record ContractOcrLegacyAutoRegistrationTask(
        UUID documentId, UUID attemptId, ContractOcrArtifactReference draft) {}

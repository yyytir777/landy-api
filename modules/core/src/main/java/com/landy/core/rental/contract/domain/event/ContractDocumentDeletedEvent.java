package com.landy.core.rental.contract.domain.event;

import java.util.UUID;

/** 계약서 삭제 요청이 커밋되면 파생 결과도 삭제한다. S3 삭제 완료까지 기다리지 않는다. */
public record ContractDocumentDeletedEvent(UUID documentId) {}

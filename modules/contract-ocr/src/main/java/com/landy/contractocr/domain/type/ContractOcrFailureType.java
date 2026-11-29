package com.landy.contractocr.domain.type;

/**
 * OCR/LLM/storage 실패 원인을 응답과 재시도 판단에 쓰는 고정 코드다.
 *
 * <p>문서의 {@code error_type} 저장값이다. DB CHECK가 없으므로 core와 상수가 어긋나면 적재가 실패한다. 상수를 core와 같게
 * 둔다.
 */
public enum ContractOcrFailureType {
    SOURCE_INVALID,
    IMAGE_DECODE_FAILED,
    IMAGE_LIMIT_EXCEEDED,
    ARTIFACT_IO_ERROR,
    LLAMAPARSE_TIMEOUT,
    LLAMAPARSE_RATE_LIMIT,
    LLAMAPARSE_UPSTREAM_ERROR,
    OPENAI_REFUSAL,
    OPENAI_INCOMPLETE,
    OPENAI_TIMEOUT,
    OPENAI_RATE_LIMIT,
    OPENAI_UPSTREAM_ERROR,
    DRAFT_SCHEMA_INVALID,
    DRAFT_BUSINESS_INVALID,
    STORAGE_FINALIZATION_FAILED,
    WORKER_TIMEOUT,
    DISPATCH_FAILED,
    CALLBACK_LOST
}

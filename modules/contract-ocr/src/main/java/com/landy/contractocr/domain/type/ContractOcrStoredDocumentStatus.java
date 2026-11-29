package com.landy.contractocr.domain.type;

/**
 * 분석 결과 보관 문서의 저장 중, 활성, 삭제 중 상태다.
 *
 * <p>{@code contract_stored_documents.status}와 문서의 {@code stored_document_status} 저장값이며 상수를 core와 같게
 * 둔다.
 */
public enum ContractOcrStoredDocumentStatus {
    STORING,
    ACTIVE,
    DELETING
}

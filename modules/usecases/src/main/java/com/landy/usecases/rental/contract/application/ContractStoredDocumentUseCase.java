package com.landy.usecases.rental.contract.application;

import java.util.UUID;

import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentDetailResponse;
import com.landy.usecases.rental.contract.application.dto.ContractStoredDocumentListResponse;

/** 본인 보관 계약서의 목록·상세 조회와 삭제 접수를 제공하는 공개 계약이다. */
public interface ContractStoredDocumentUseCase {

    /** 사용자가 보관 중인 활성 계약서를 선택 건물 범위로 제한해 조회한다. */
    ContractStoredDocumentListResponse getDocuments(Long userId, Long propertyId, int page, int size);

    /** 보관 문서의 소유권을 확인한 후 저장된 검수 파일을 읽어 상세 결과를 구성한다. */
    ContractStoredDocumentDetailResponse getDocument(Long userId, UUID documentId);

    /** 소유 문서의 삭제 상태 전환과 실제 파일 삭제 요청을 같은 트랜잭션에 남긴다. 파일 삭제 완료는 후속 outbox 처리가 담당한다. */
    void delete(Long userId, UUID documentId);
}

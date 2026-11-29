package com.landy.usecases.rental.contract.application;

import com.landy.usecases.rental.contract.application.dto.ContractDraftResponse;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationCommand;
import com.landy.usecases.rental.contract.application.dto.ContractTenantRegistrationResponse;
import com.landy.usecases.rental.contract.application.dto.SaveContractDraftCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;

/** 본인 계약서 초안의 조회·수정과 제외·검수 재요청·임차인 등록을 제공하는 공개 계약이다. */
public interface ContractDocumentUseCase {

    /** 소유 문서를 잠근 뒤 제외 결정과 전체 작업 상태, 결과 알림 적재, 파일 삭제 요청을 같은 트랜잭션으로 확정한다. */
    ContractDocumentSnapshot discard(Long userId, String jobId, String documentIdValue);

    /** 실패 문서의 검수 재요청을 멱등하게 접수한다. 새 분석을 실행하지 않고 재시도 자격과 대기 상태 전환을 저장 작업에 맡긴다. */
    ContractDocumentSnapshot retry(Long userId, String jobId, String documentId, String idempotencyKey);

    /** 소유 문서의 검수값을 임차인으로 등록하며 같은 요청의 중복 생성은 등록 영수증으로 막는다. */
    ContractTenantRegistrationResponse register(
            Long userId,
            String jobId,
            String documentId,
            String idempotencyKey,
            ContractTenantRegistrationCommand command);

    /** 문서 소유권과 보관 완료 상태를 확인하는 조회 작업을 통해 현재 검수값을 제공한다. */
    ContractDraftResponse getDraft(Long userId, String jobId, String documentId);

    /** 검수값의 새 파일 버전을 먼저 저장한 뒤 현재 revision일 때만 DB 참조를 교체하는 작업에 맡긴다. */
    ContractDraftResponse saveDraft(Long userId, String jobId, String documentId, SaveContractDraftCommand command);
}

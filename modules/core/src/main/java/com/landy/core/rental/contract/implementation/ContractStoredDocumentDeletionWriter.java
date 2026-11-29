package com.landy.core.rental.contract.implementation;

import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractStoredDocument;
import com.landy.core.rental.contract.domain.event.ContractDocumentDeletedEvent;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 사용자의 보관 문서 삭제 요청을 삭제 중 전환과 파일 삭제 적재로 확정하며 호출자의 쓰기 트랜잭션에 참여한다. */
@Component
@RequiredArgsConstructor
public class ContractStoredDocumentDeletionWriter {

    private final ContractStorageOutboxAppender contractStorageOutboxAppender;
    private final ApplicationEventPublisher eventPublisher;

    /** 삭제 가능한 보관 문서를 삭제 중으로 바꾸고 대기 승격을 중단한 뒤 파일 삭제를 적재한다. 상태가 맞지 않으면 기존 삭제 불가 오류로 반환한다. */
    public void enqueueDeletion(ContractStoredDocument document, UUID documentId) {
        try {
            // DB를 삭제 중으로 바꾸는 것과 S3 purge 요청 적재를 함께 커밋한다.
            // 저장 중(STORING) 문서의 삭제 불가 판정은 beginDeletion만 하므로 purge 적재보다 먼저 호출한다.
            document.beginDeletion();
            // 대기 중 승격 중단은 enqueuePurge가 같은 트랜잭션에서 함께 처리한다.
            contractStorageOutboxAppender.enqueuePurge(documentId, document.getS3Prefix());
            eventPublisher.publishEvent(new ContractDocumentDeletedEvent(documentId));
        } catch (IllegalStateException exception) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_STORED_DOCUMENT_DELETE_NOT_READY);
        }
    }
}

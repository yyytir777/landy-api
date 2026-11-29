package com.landy.core.rental.contract.implementation;

import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.contract.domain.entity.ContractDocument;
import com.landy.core.rental.contract.domain.event.ContractDocumentDeletedEvent;
import com.landy.core.usage.domain.type.UsageFeature;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 사용자 문서 제외 결정의 상태 전이와 임시 파일 삭제 적재를 담당하며 호출 서비스의 쓰기 트랜잭션에 참여한다. */
@Component
@RequiredArgsConstructor
public class ContractDocumentDecisionWriter {

    private final UsageAllowanceManager usageAllowanceManager;

    private final ContractStorageOutboxAppender contractStorageOutboxAppender;
    private final ContractDocumentKeyFactory keyFactory;
    private final ApplicationEventPublisher eventPublisher;

    /** 문서의 제외 상태 전이를 수행하고 허용되지 않는 결정은 기존 업무 오류로 변환한다. 소유권은 호출자가 먼저 확인한다. */
    public void discard(ContractDocument document) {
        try {
            document.markDiscarded();
        } catch (IllegalStateException exception) {
            throw BusinessException.of(ErrorCode.CONTRACT_OCR_DOCUMENT_NOT_DISCARDABLE);
        }
        usageAllowanceManager.settle(
                document.getUserId(),
                UsageFeature.CONTRACT_REGISTRATION,
                document.getDocumentPublicId().toString(),
                false);
    }

    /** 제외 문서의 임시 파일 삭제를 적재하고 연결된 분석 결과 정리를 위한 삭제 이벤트를 발행한다. */
    public void enqueueDeletion(ContractDocument document, Long userId, UUID documentId) {
        String documentPrefix =
                keyFactory.documentPrefix(userId, document.getJobPublicId().toString(), documentId.toString());
        contractStorageOutboxAppender.enqueuePurge(documentId, documentPrefix);
        eventPublisher.publishEvent(new ContractDocumentDeletedEvent(documentId));
    }
}

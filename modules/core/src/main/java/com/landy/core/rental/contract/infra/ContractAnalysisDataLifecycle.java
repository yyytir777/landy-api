package com.landy.core.rental.contract.infra;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.account.UserDataLifecycle;
import com.landy.core.rental.contract.domain.event.ContractDocumentDeletedEvent;
import com.landy.core.rental.contract.infra.persistence.ContractAnalysisRetentionRepository;

/** API에 선택 분석 모듈이 없어도 탈퇴·문서 삭제의 파생 개인정보 정리가 유지되도록 공통 삭제 흐름에 참여한다. */
@Component
@Order(90)
@RequiredArgsConstructor
public class ContractAnalysisDataLifecycle implements UserDataLifecycle {

    private final ContractAnalysisRetentionRepository contractAnalysisRetentionRepository;
    private final Clock clock;

    /** 기존 탈퇴 정리 로그에서 분석 데이터의 책임을 구별하는 컨텍스트 이름을 유지한다. */
    @Override
    public String context() {
        return "contract-ocr-analysis";
    }

    /** 사용자 탈퇴 트랜잭션에 참여해 선택 분석 결과와 요청 정보를 함께 정리한다. */
    @Override
    public void deleteForUser(Long userId) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        contractAnalysisRetentionRepository.eraseForUser(userId, deletedAt);
    }

    /** 문서 삭제와 분석 개인정보 정리를 함께 커밋·롤백한다. 커밋 뒤 별도 처리로 넘기지 않아 삭제 연동의 유실을 막는다. */
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void deleteForDocument(ContractDocumentDeletedEvent event) {
        LocalDateTime deletedAt = LocalDateTime.now(clock);
        contractAnalysisRetentionRepository.eraseForDocument(event.documentId(), deletedAt);
    }
}

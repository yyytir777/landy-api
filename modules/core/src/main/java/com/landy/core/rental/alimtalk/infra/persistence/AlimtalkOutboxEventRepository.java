package com.landy.core.rental.alimtalk.infra.persistence;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;

@Repository
public interface AlimtalkOutboxEventRepository extends JpaRepository<AlimtalkOutboxEvent, Long> {

    Optional<AlimtalkOutboxEvent> findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(
            Long alimtalkId);

    /** READY를 획득한 호출만 공급자에 제출할 수 있다. 재실행과 동시에 들어온 호출의 이중 과금을 막는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update AlimtalkOutboxEvent o
            set o.status = com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus.PENDING,
                o.submittedAt = :now, o.updatedAt = :now
            where o.alimtalkOutboxEventId = :outboxEventId
              and o.deletedAt is null
              and o.status = com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus.READY
            """)
    int claimReady(@Param("outboxEventId") Long outboxEventId, @Param("now") LocalDateTime now);

    /** 확인한 내용이나 발송 자격이 달라진 미제출 요청만 취소한다. 제출된 시도나 운영자가 닫은 상태는 건드리지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update AlimtalkOutboxEvent o
            set o.status = com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus.FAILED,
                o.providerCode = 'INELIGIBLE', o.updatedAt = :now
            where o.alimtalkOutboxEventId = :outboxEventId
              and o.deletedAt is null
              and o.status = com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus.READY
            """)
    int cancelReady(@Param("outboxEventId") Long outboxEventId, @Param("now") LocalDateTime now);

    /**
     * 제출했지만 결과를 받지 못한 건을 주어진 최종 상태로 종결한다. 공급자 결과 기록과 운영자의 수동 종결이 같은 조건을
     * 쓴다.
     *
     * <p>{@code PENDING}으로 한정하는 것이 이 쿼리의 전부다. {@code READY}까지 열어 주면 제출한 적 없는 건이
     * 접수됨으로 남고, 이미 끝난 건까지 열어 주면 공급자가 알려 준 사실을 사람 입력이 덮는다.
     *
     * <p>{@code PENDING}에는 messageId가 없으므로(그 값은 결과와 함께만 기록된다) 여기서 덮어써도 잃을 값이 없다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update AlimtalkOutboxEvent o
            set o.status = :status, o.messageId = :messageId,
                o.providerCode = :providerCode, o.updatedAt = :now
            where o.alimtalkOutboxEventId = :outboxEventId
              and o.deletedAt is null
              and o.status = com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus.PENDING
            """)
    int finishPending(
            @Param("outboxEventId") Long outboxEventId,
            @Param("status") AlimtalkStatus status,
            @Param("messageId") String messageId,
            @Param("providerCode") String providerCode,
            @Param("now") LocalDateTime now);
}

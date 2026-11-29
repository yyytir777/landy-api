package com.landy.batch.rental.alimtalk.infra.batch.persistence;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;

/**
 * 납부일 발송 Step이 남은 READY를 읽고, 제출하지 않을 건을 종료하는 배치 전용 쿼리다.
 *
 * <p>대상 컬럼은 사용자 경로도 쓰는 상태·공급자 코드라 core 매핑을 그대로 쓴다. 선점(READY→PENDING)과 결과 기록은
 * 사용자 경로와 같은 core 저장소가 소유한다.
 */
public interface DueAlimtalkOutboxRepository extends Repository<AlimtalkOutboxEvent, Long> {

    /** 제출 또는 미발송 종료할 납부일 outbox다. 상태가 바뀌어도 누락되지 않도록 ID로 다음 범위를 읽는다. */
    @Query("""
            select o
            from AlimtalkOutboxEvent o
            join Alimtalk a on a.alimtalkId = o.alimtalkId and a.deletedAt is null
            where o.deletedAt is null
              and o.status = com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus.READY
              and a.type = com.landy.core.rental.alimtalk.domain.type.AlimtalkType.DUE
              and a.targetDate <= :targetDate
              and o.alimtalkOutboxEventId > :afterId
            order by o.alimtalkOutboxEventId asc
            """)
    List<AlimtalkOutboxEvent> findReadyDueAfter(
            @Param("targetDate") LocalDate targetDate, @Param("afterId") long afterId, Pageable pageable);

    /**
     * 아직 제출하지 않은 건만 종료한다. 이미 접수 중인 PENDING을 미발송으로 덮지 않는다.
     *
     * <p>어드민의 수동 종료도 같은 조건을 자기 저장소에 둔다. READY 한정이 이중 과금·거짓 실패를 막는 경계이므로 둘 중
     * 하나만 고치지 않는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update AlimtalkOutboxEvent o
            set o.status = com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus.FAILED,
                o.providerCode = :providerCode, o.updatedAt = :now
            where o.alimtalkOutboxEventId = :outboxEventId
              and o.deletedAt is null
              and o.status = com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus.READY
            """)
    int discardReady(
            @Param("outboxEventId") Long outboxEventId,
            @Param("providerCode") String providerCode,
            @Param("now") LocalDateTime now);
}

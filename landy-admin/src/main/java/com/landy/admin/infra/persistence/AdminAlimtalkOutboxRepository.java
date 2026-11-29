package com.landy.admin.infra.persistence;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminAlimtalkOutbox;
import com.landy.admin.domain.type.AdminAlimtalkStatus;

/**
 * 운영자가 좌초한 알림톡 시도를 확인하고 종결하는 관리자 쿼리다.
 *
 * <p>종결 쿼리는 사용자 경로·배치의 선점과 공급자 결과 기록이 같은 행에 거는 조건과 짝을 이룬다. READY 한정은 발송 경로의
 * READY 선점과, PENDING 한정은 공급자 결과 기록과 서로 덮어쓰지 않게 하는 경계다. 술어(삭제 제외, 상태 한정)가 하나라도
 * 다르면 이중 과금이나 거짓 실패가 생기므로 한쪽만 고치지 않는다. 호출자 트랜잭션 안에서 실행하며 영속성 컨텍스트를 비운다.
 */
public interface AdminAlimtalkOutboxRepository extends Repository<AdminAlimtalkOutbox, Long> {

    Optional<AdminAlimtalkOutbox> findById(Long alimtalkOutboxEventId);

    /** 운영자가 화면에서 본 최신 시도다. 알림톡 행 자체의 삭제 여부는 보지 않는다. */
    Optional<AdminAlimtalkOutbox> findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(
            Long alimtalkId);

    /**
     * 아직 제출하지 않은 건만 종료한다. 조회 뒤 리스너가 선점해 PENDING이 된 건을 미발송으로 덮지 않는다.
     *
     * <p>납부일 배치의 미발송 종료도 같은 조건을 자기 저장소에 둔다. 공급자 식별자·제출 시각은 바꾸지 않는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update AdminAlimtalkOutbox o
            set o.status = com.landy.admin.domain.type.AdminAlimtalkStatus.FAILED,
                o.providerCode = :providerCode, o.updatedAt = :now
            where o.alimtalkOutboxEventId = :outboxEventId
              and o.deletedAt is null
              and o.status = com.landy.admin.domain.type.AdminAlimtalkStatus.READY
            """)
    int discardReady(
            @Param("outboxEventId") Long outboxEventId,
            @Param("providerCode") String providerCode,
            @Param("now") LocalDateTime now);

    /**
     * 제출했지만 결과를 받지 못한 건을 주어진 최종 상태로 종결한다. 공급자 결과 기록과 같은 PENDING 한정 조건이라 늦게 온
     * 공급자 결과와 서로 덮어쓰지 않는다. {@code PENDING}에는 messageId가 없으므로 여기서 덮어써도 잃을 값이 없다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update AdminAlimtalkOutbox o
            set o.status = :status, o.messageId = :messageId,
                o.providerCode = :providerCode, o.updatedAt = :now
            where o.alimtalkOutboxEventId = :outboxEventId
              and o.deletedAt is null
              and o.status = com.landy.admin.domain.type.AdminAlimtalkStatus.PENDING
            """)
    int finishPending(
            @Param("outboxEventId") Long outboxEventId,
            @Param("status") AdminAlimtalkStatus status,
            @Param("messageId") String messageId,
            @Param("providerCode") String providerCode,
            @Param("now") LocalDateTime now);
    /** 사용량 예약이 남은 UNKNOWN을 운영자가 확인한 결과로만 닫는다. 선행 검증은 같은 사용자 잠금 아래 수행한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update AdminAlimtalkOutbox o
            set o.status = :status, o.messageId = :messageId,
                o.providerCode = :providerCode, o.updatedAt = :now
            where o.alimtalkOutboxEventId = :outboxEventId
              and o.deletedAt is null
              and o.status = com.landy.admin.domain.type.AdminAlimtalkStatus.UNKNOWN
            """)
    int finishUnknown(
            @Param("outboxEventId") Long outboxEventId,
            @Param("status") AdminAlimtalkStatus status,
            @Param("messageId") String messageId,
            @Param("providerCode") String providerCode,
            @Param("now") LocalDateTime now);
}

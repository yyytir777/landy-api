package com.landy.admin.infra.persistence;

import java.time.LocalDateTime;
import java.util.List;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminNotificationOutbox;

/**
 * 관리자 알림 적재와 발송의 선점·결과 기록이 쓰는 notification_outbox 쿼리다.
 *
 * <p>사용자 경로·배치의 발송기가 같은 행을 같은 조건으로 선점한다. 선점 조건(상태 목록, 시도 횟수, 재시도 지연)과 비관적 잠금이
 * 그쪽과 하나라도 다르면 두 발송기가 같은 행을 함께 보내거나 서로 놓친다. 관리자 쓰기와 사용자 경로의 선점이 서로를 올바르게
 * 배제하는지는 core 데이터 계약 검증이 실제로 교차 선점해 확인한다.
 */
public interface AdminNotificationOutboxRepository extends Repository<AdminNotificationOutbox, Long> {

    <S extends AdminNotificationOutbox> List<S> saveAll(Iterable<S> outboxes);

    /**
     * 발송 대상 조회. SENDING을 포함해, 발송 도중 크래시로 방치된(재시도 지연 시간 경과) 행도 함께 회수한다.
     *
     * <p>PENDING은 생성과 관리자 requeue에서 attempts=0·lastAttemptedAt=null로 초기화되므로, maxAttempts가 1 이상이면
     * 재시도 조건을 항상 만족한다. 그래서 상태별 분기 없이 한 조건으로 합칠 수 있다.
     *
     * <p>상태 목록은 파라미터가 아닌 리터럴이어야 한다. 그래야 PostgreSQL이 부분 인덱스
     * {@code ix_notification_outbox_dispatch_ready}의 조건을 증명해 createdAt 정렬까지 인덱스로 해결하고, 누적된
     * SENT/SKIPPED 이력을 정렬 대상에서 제외한다. 잠금은 SKIP LOCKED 없이 다른 발송기의 선점 커밋을 기다린 뒤 조건을 다시
     * 평가한다. 그 사이 SENDING으로 바뀐 행은 재시도 지연 조건에서 빠진다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select outbox
        from AdminNotificationOutbox outbox
        where outbox.deletedAt is null
          and outbox.status in (
                com.landy.admin.domain.type.AdminNotificationDeliveryStatus.PENDING,
                com.landy.admin.domain.type.AdminNotificationDeliveryStatus.SENDING,
                com.landy.admin.domain.type.AdminNotificationDeliveryStatus.FAILED
          )
          and outbox.attempts < :maxAttempts
          and (
                outbox.lastAttemptedAt is null
                or outbox.lastAttemptedAt <= :retryBefore
          )
        order by outbox.createdAt asc
        """)
    List<AdminNotificationOutbox> findAllReadyToDispatch(
            @Param("maxAttempts") int maxAttempts, @Param("retryBefore") LocalDateTime retryBefore, Pageable pageable);

    /** 지목 발송의 선점과 결과 기록이 삭제되지 않은 행만 비관적 잠금으로 다시 읽는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<AdminNotificationOutbox> findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(List<Long> ids);
}

package com.landy.core.notification.infra.persistence;

import java.time.LocalDateTime;
import java.util.List;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.notification.domain.entity.NotificationOutboxEvent;

@Repository
public interface NotificationOutboxEventRepository extends JpaRepository<NotificationOutboxEvent, Long> {

    /**
     * 발송 대상 조회. SENDING을 포함해, 발송 도중 크래시로 방치된(재시도 지연 시간 경과) 행도 함께 회수한다.
     *
     * <p>PENDING은 생성과 관리자 requeue에서 attempts=0·lastAttemptedAt=null로 초기화되므로, maxAttempts가 1 이상이면
     * 재시도 조건을 항상 만족한다. 그래서 상태별 분기 없이 한 조건으로 합칠 수 있다.
     *
     * <p>상태 목록은 파라미터가 아닌 리터럴이어야 한다. 그래야 PostgreSQL이 부분 인덱스
     * {@code ix_notification_outbox_dispatch_ready}의 조건을 증명해 createdAt 정렬까지 인덱스로 해결하고,
     * 누적된 SENT/SKIPPED 이력을 정렬 대상에서 제외한다. 목록을 바꾸면 V46 인덱스 조건도 함께 바꿔야 한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select outbox
        from NotificationOutboxEvent outbox
        where outbox.deletedAt is null
          and outbox.status in (
                com.landy.core.notification.domain.type.NotificationDeliveryStatus.PENDING,
                com.landy.core.notification.domain.type.NotificationDeliveryStatus.SENDING,
                com.landy.core.notification.domain.type.NotificationDeliveryStatus.FAILED
          )
          and outbox.attempts < :maxAttempts
          and (
                outbox.lastAttemptedAt is null
                or outbox.lastAttemptedAt <= :retryBefore
          )
        order by outbox.createdAt asc
        """)
    List<NotificationOutboxEvent> findAllReadyToDispatch(
            @Param("maxAttempts") int maxAttempts, @Param("retryBefore") LocalDateTime retryBefore, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<NotificationOutboxEvent> findAllByNotificationOutboxEventIdInAndDeletedAtIsNull(List<Long> ids);
}

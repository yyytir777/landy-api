package com.landy.admin.infra.persistence;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminNotificationOutbox;
import com.landy.admin.domain.type.AdminNotificationDeliveryStatus;

/**
 * 발송 상태와 오류로 알림 발송 이력을 검색하고 운영자가 재처리할 outbox를 찾는 관리자 전용 조회다.
 * 재처리는 조회한 {@link AdminNotificationOutbox}의 변경 감지로 바뀐 컬럼만 쓴다.
 */
public interface AdminNotificationOutboxQueryRepository extends Repository<AdminNotificationOutbox, Long> {

    String BASE_QUERY = """
        select o from AdminNotificationOutbox o
        where o.deletedAt is null
          and (:userId is null or o.userId = :userId)
          and (:status is null or o.status = :status)
          and (:errorCode is null or o.lastErrorCode = :errorCode)
        """;

    @Query(BASE_QUERY)
    Page<AdminNotificationOutbox> findAllByAdminFilter(
            @Param("userId") Long userId,
            @Param("status") AdminNotificationDeliveryStatus status,
            @Param("errorCode") String errorCode,
            Pageable pageable);

    @Query(BASE_QUERY + """
          and (:notificationId is null or o.notificationId = :notificationId)
          and (:fcmTokenId is null or o.fcmTokenId = :fcmTokenId)
          and (cast(:lastAttemptedStart as timestamp) is null or o.lastAttemptedAt >= :lastAttemptedStart)
          and (cast(:lastAttemptedEnd as timestamp) is null or o.lastAttemptedAt < :lastAttemptedEnd)
          and (cast(:sentStart as timestamp) is null or o.sentAt >= :sentStart)
          and (cast(:sentEnd as timestamp) is null or o.sentAt < :sentEnd)
        """)
    Page<AdminNotificationOutbox> findAllByAdminFilter(
            @Param("userId") Long userId,
            @Param("status") AdminNotificationDeliveryStatus status,
            @Param("errorCode") String errorCode,
            @Param("notificationId") Long notificationId,
            @Param("fcmTokenId") Long fcmTokenId,
            @Param("lastAttemptedStart") LocalDateTime lastAttemptedStart,
            @Param("lastAttemptedEnd") LocalDateTime lastAttemptedEnd,
            @Param("sentStart") LocalDateTime sentStart,
            @Param("sentEnd") LocalDateTime sentEnd,
            Pageable pageable);

    Optional<AdminNotificationOutbox> findByNotificationOutboxEventIdAndDeletedAtIsNull(Long outboxId);
}

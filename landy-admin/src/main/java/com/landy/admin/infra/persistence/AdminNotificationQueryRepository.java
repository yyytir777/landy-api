package com.landy.admin.infra.persistence;

import java.time.LocalDate;
import java.time.LocalDateTime;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminNotification;
import com.landy.admin.domain.type.AdminNotificationType;

/** 알림 목록의 관리자 검색 조건을 소유한다. */
public interface AdminNotificationQueryRepository extends Repository<AdminNotification, Long> {

    String BASE_QUERY = """
        select n from AdminNotification n
        where n.deletedAt is null
          and (:userId is null or n.userId = :userId)
          and (:type is null or n.type = :type)
          and (:isRead is null or n.isRead = :isRead)
        """;

    @Query(BASE_QUERY)
    Page<AdminNotification> findAllByAdminFilter(
            @Param("userId") Long userId,
            @Param("type") AdminNotificationType type,
            @Param("isRead") Boolean isRead,
            Pageable pageable);

    @Query(BASE_QUERY + """
          and (:notificationId is null or n.notificationId = :notificationId)
          and (:tenantId is null or n.tenantId = :tenantId)
          and (:titlePattern is null or lower(n.title) like :titlePattern escape '!')
          and (cast(:createdStart as timestamp) is null or n.createdAt >= :createdStart)
          and (cast(:createdEnd as timestamp) is null or n.createdAt < :createdEnd)
          and (cast(:targetFrom as date) is null or n.targetDate >= :targetFrom)
          and (cast(:targetTo as date) is null or n.targetDate <= :targetTo)
        """)
    Page<AdminNotification> findAllByAdminFilter(
            @Param("userId") Long userId,
            @Param("type") AdminNotificationType type,
            @Param("isRead") Boolean isRead,
            @Param("notificationId") Long notificationId,
            @Param("tenantId") Long tenantId,
            @Param("titlePattern") String titlePattern,
            @Param("createdStart") LocalDateTime createdStart,
            @Param("createdEnd") LocalDateTime createdEnd,
            @Param("targetFrom") LocalDate targetFrom,
            @Param("targetTo") LocalDate targetTo,
            Pageable pageable);
}

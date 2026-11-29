package com.landy.batch.notification.infra.batch.persistence;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.domain.type.NotificationType;

/**
 * 일일 예약 알림 Job이 재실행 멱등성을 판단할 때 읽는 생성 이력 조회다. 상태를 바꾸는 메서드는 두지 않는다.
 *
 * <p>읽는 컬럼은 모두 core 수신함 경로가 쓰는 공용 매핑이라 별도 엔티티 없이 core {@link Notification}을 읽는다.
 */
public interface DailyNotificationHistoryRepository extends Repository<Notification, Long> {

    /** Batch 재실행 멱등성 판단용 생성 이력은 soft delete된 알림까지 포함한다. */
    List<Notification> findAllByTenantIdInAndTypeInAndTargetDateIn(
            Collection<Long> tenantIds, Collection<NotificationType> types, Collection<LocalDate> targetDates);

    /**
     * 기준일에 미납 알림이 이미 생성된 임차인을 찾는다. soft delete된 알림도 포함한다.
     *
     * <p>생성일 계산식은 V37 {@code ux_notifications_overdue_daily} 인덱스의 식과 같아야 한다. 바꾸면 인덱스가 막는
     * 중복과 여기서 거르는 중복이 달라진다.
     */
    @Query(value = """
                    select distinct notification.tenant_id
                    from notifications notification
                    where notification.tenant_id in (:tenantIds)
                      and notification.type = 'OVERDUE'
                      and notification.target_date
                          + coalesce(notification.days_after_due_date, 1) = :generationDate
                    """, nativeQuery = true)
    List<Long> findOverdueTenantIdsGeneratedOn(
            @Param("tenantIds") Collection<Long> tenantIds, @Param("generationDate") LocalDate generationDate);
}

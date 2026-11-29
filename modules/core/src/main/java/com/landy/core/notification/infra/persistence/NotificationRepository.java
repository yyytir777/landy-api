package com.landy.core.notification.infra.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.landy.core.notification.domain.entity.Notification;

@Repository
public interface NotificationRepository extends JpaRepository<Notification, Long> {

    Optional<Notification> findByNotificationIdAndDeletedAtIsNull(Long notificationId);

    Slice<Notification> findSliceByUserIdAndDeletedAtIsNull(Long userId, Pageable pageable);

    List<Notification> findAllByNotificationIdInAndDeletedAtIsNull(List<Long> notificationIds);

    List<Notification> findAllByUserIdAndIsReadFalseAndDeletedAtIsNull(Long userId);

    long countByUserIdAndIsReadFalseAndDeletedAtIsNull(Long userId);
}

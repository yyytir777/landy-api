package com.landy.admin.infra.persistence;

import java.util.Optional;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminNotification;

/** 관리자가 적재하는 알림의 저장과 발송 직전 재확인 조회다. 읽음 표시·삭제는 사용자 경로가 소유하므로 노출하지 않는다. */
public interface AdminNotificationRepository extends Repository<AdminNotification, Long> {

    AdminNotification save(AdminNotification notification);

    Optional<AdminNotification> findByNotificationIdAndDeletedAtIsNull(Long notificationId);
}

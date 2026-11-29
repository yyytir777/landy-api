package com.landy.core.notification.implementation.inbox;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.notification.domain.entity.Notification;
import com.landy.core.notification.infra.persistence.NotificationRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.notification.application.dto.ReadNotificationsCommand;

@Component
@RequiredArgsConstructor
public class NotificationReader {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Sort SORT = Sort.by(Sort.Direction.DESC, "notificationId");
    private final NotificationRepository notificationRepository;

    /** 삭제되지 않은 사용자 알림을 최신 ID 순으로 읽는다. 한 번에 읽는 수를 최대 100건으로 제한해 알림함 조회 비용을 제어한다. */
    public Slice<Notification> readPage(Long userId, PageQuery pageQuery) {
        PageRequest notificationPage =
                PageRequest.of(pageQuery.pageIndex(), Math.min(pageQuery.size(), MAX_PAGE_SIZE), SORT);
        return notificationRepository.findSliceByUserIdAndDeletedAtIsNull(userId, notificationPage);
    }

    /** 삭제되지 않은 미읽음 알림만 세어 알림 배지에 숨겨진 이력이 포함되지 않게 한다. */
    public long countUnread(Long userId) {
        return notificationRepository.countByUserIdAndIsReadFalseAndDeletedAtIsNull(userId);
    }

    /** 활성 알림의 존재와 소유권을 함께 확인해 상세 조회·읽음·삭제가 같은 접근 규칙을 사용하게 한다. */
    public Notification requireOwned(Long userId, Long notificationId) {
        Notification notification = notificationRepository
                .findByNotificationIdAndDeletedAtIsNull(notificationId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.NOTIFICATION_NOT_FOUND));
        requireOwner(userId, notification);
        return notification;
    }

    /** 읽음 요청의 선택 조건을 해석하는 공통 조회로 위임한다. ID 목록 누락과 빈 목록의 서로 다른 의미를 그대로 전달한다. */
    public List<Notification> readSelection(Long userId, ReadNotificationsCommand command) {
        return readSelection(userId, command.notificationIds());
    }

    /** null은 전체 미읽음, 빈 목록은 변경 없음이다. 모든 ID 권한을 확인한 뒤에만 변경 대상으로 돌려준다. */
    private List<Notification> readSelection(Long userId, List<Long> notificationIds) {
        if (notificationIds == null)
            return notificationRepository.findAllByUserIdAndIsReadFalseAndDeletedAtIsNull(userId);
        if (notificationIds.isEmpty()) return List.of();
        List<Notification> notifications =
                notificationRepository.findAllByNotificationIdInAndDeletedAtIsNull(notificationIds);
        Map<Long, Notification> notificationsById =
                notifications.stream().collect(Collectors.toMap(Notification::getNotificationId, Function.identity()));
        return notificationIds.stream()
                .map(notificationId -> {
                    Notification notification = notificationsById.get(notificationId);
                    if (notification == null) throw BusinessException.of(ErrorCode.NOTIFICATION_NOT_FOUND);
                    requireOwner(userId, notification);
                    return notification;
                })
                .toList();
    }

    /** 조회된 알림이 요청 사용자 소유인지 확인하여 읽기와 변경 모두에서 타인 접근을 차단한다. */
    private void requireOwner(Long userId, Notification notification) {
        if (!Objects.equals(notification.getUserId(), userId))
            throw BusinessException.of(ErrorCode.NOTIFICATION_FORBIDDEN);
    }
}

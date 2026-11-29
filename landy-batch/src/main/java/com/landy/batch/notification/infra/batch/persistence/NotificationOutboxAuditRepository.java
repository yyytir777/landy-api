package com.landy.batch.notification.infra.batch.persistence;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.core.notification.domain.entity.NotificationOutboxEvent;

/**
 * 일일 발송 점검 Job이 끝나지 않은 알림 outbox를 세는 batch 전용 조회다. 상태를 바꾸는 메서드는 두지 않는다.
 *
 * <p>읽는 컬럼은 모두 core 발송 경로가 쓰는 공용 매핑이라 별도 엔티티 없이 core {@link NotificationOutboxEvent}를 읽는다.
 */
public interface NotificationOutboxAuditRepository extends Repository<NotificationOutboxEvent, Long> {

    /**
     * 끝나지 않은 채 {@code before}보다 오래 머문 행을 센다.
     *
     * <p>재시도 한도는 보지 않는다. 기회가 남았든 소진했든, 발송 창이 모두 닫힌 뒤에도 남아 있으면 똑같이
     * 사람이 봐야 하는 건이다. 시각으로 거르는 이유는 방금 만들어져 아직 발송 중인 행을 잔여로 세지 않기
     * 위해서다. 결제 감지 푸시처럼 하루 중 아무 때나 생기는 행이 있다.
     */
    @Query("""
        select count(outbox)
        from NotificationOutboxEvent outbox
        where outbox.deletedAt is null
          and outbox.status in (
                com.landy.core.notification.domain.type.NotificationDeliveryStatus.PENDING,
                com.landy.core.notification.domain.type.NotificationDeliveryStatus.SENDING,
                com.landy.core.notification.domain.type.NotificationDeliveryStatus.FAILED
          )
          and outbox.updatedAt < :before
        """)
    long countUnresolvedBefore(@Param("before") LocalDateTime before);
}

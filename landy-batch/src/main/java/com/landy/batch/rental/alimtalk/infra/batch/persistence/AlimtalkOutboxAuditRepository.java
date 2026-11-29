package com.landy.batch.rental.alimtalk.infra.batch.persistence;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;

/** 일일 발송 점검 Job이 끝나지 않은 알림톡 시도를 세는 배치 전용 집계다. */
public interface AlimtalkOutboxAuditRepository extends Repository<AlimtalkOutboxEvent, Long> {

    /**
     * 끝나지 않은 채 {@code before}보다 오래 머문 행을 센다.
     *
     * <p>유형을 가리지 않는다. 임대인이 직접 보내는 미납 안내(OVERDUE)도 같은 방식으로 좌초하는데, 납부일
     * 배치만 보던 집계에서는 그쪽이 통째로 빠져 있었다.
     *
     * <p>{@code READY}는 제출조차 못 한 것이고 {@code PENDING}은 제출했는데 결과를 모르는 것이다. 둘 다
     * 남아 있으면 안 되지만 조치가 다르므로, 보고는 함께 하고 판단은 어드민 이력에서 한다.
     *
     * <p>접수 여부가 불명인 {@code UNKNOWN}은 종결 상태지만 무료 횟수 예약이 남아 있으면 운영자가 공급자 결과를 확인해
     * 정산해야 한다. 이 신호가 없으면 사용자의 무료 횟수가 예약 중으로 계속 묶이므로 같은 보고에 포함한다.
     * 무제한(Pro) 근거의 예약은 잔액을 묶지 않으므로 세지 않는다. 운영자 종결은 그 예약도 닫을 수 있다.
     */
    @Query("""
            select count(o)
            from AlimtalkOutboxEvent o
            where o.deletedAt is null
              and o.updatedAt < :before
              and (o.status in (com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus.READY,
                                com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus.PENDING)
                   or (o.status = com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus.UNKNOWN
                       and exists (
                           select r.usageReservationId
                           from UsageReservation r
                           where r.deletedAt is null
                             and r.feature = com.landy.core.usage.domain.type.UsageFeature.ALIMTALK
                             and r.resourceKey = cast(o.alimtalkId as String)
                             and r.unlimited = false
                             and r.status = com.landy.core.usage.domain.type.UsageReservationStatus.RESERVED)))
            """)
    long countUnresolvedBefore(@Param("before") LocalDateTime before);
}

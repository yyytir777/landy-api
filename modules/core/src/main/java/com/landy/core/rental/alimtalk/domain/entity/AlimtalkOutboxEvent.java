package com.landy.core.rental.alimtalk.domain.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;

/**
 * 알림톡 한 건을 공급자에 제출한 시도다.
 *
 * <p>{@link AlimtalkStatus#READY}와 {@link AlimtalkStatus#PENDING}을 나누는 것이 이 엔티티의 핵심이다. READY는 아직
 * 제출조차 하지 않은 건이라 다시 보내도 안전하고, PENDING은 제출했는데 응답을 받지 못한 건이라 재전송이 곧
 * 이중 과금이다. 둘을 한 상태로 묶으면 "회수는 곧 재전송"이 되어 자동 정리를 아예 포기해야 한다.
 *
 * <p>상태 전이 메서드를 두지 않는다. 선점·종결은 상태 조건을 건 UPDATE 쿼리로만 한다. 조회한 엔티티를 고쳐 저장하면
 * 그 사이의 운영자 종결이나 탈퇴 삭제를 오래된 값으로 덮어쓸 수 있다.
 */
@Entity
@Table(name = "alimtalk_outbox")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AlimtalkOutboxEvent extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "alimtalk_outbox_event_id")
    private Long alimtalkOutboxEventId;

    @Column(name = "alimtalk_id", nullable = false)
    private Long alimtalkId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private AlimtalkStatus status;

    @Column(name = "message_id", length = 100)
    private String messageId;

    @Column(name = "provider_code", length = 32)
    private String providerCode;

    /** 공급자에 실제로 제출한 시각이다. 이 값이 있으면 재전송은 이중 발송 위험을 안는다. */
    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    private AlimtalkOutboxEvent(Long alimtalkId) {
        this.alimtalkId = alimtalkId;
        this.status = AlimtalkStatus.READY;
    }

    /** 아직 제출하지 않은 발송 시도다. */
    public static AlimtalkOutboxEvent ready(Long alimtalkId) {
        return new AlimtalkOutboxEvent(alimtalkId);
    }
}

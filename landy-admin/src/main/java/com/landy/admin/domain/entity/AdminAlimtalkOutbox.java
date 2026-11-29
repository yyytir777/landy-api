package com.landy.admin.domain.entity;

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

import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 알림톡 한 건을 공급자에 제출한 시도(alimtalk_outbox 행)다. 적재·선점·공급자 결과 기록은 사용자 경로와 배치가 소유하고, 관리자는
 * 최신 시도를 읽고 좌초한 시도를 운영자 판단으로 종결만 한다.
 *
 * <p>상태 전이 메서드를 두지 않는다. 종결은 상태 조건을 건 UPDATE 쿼리로만 한다. 조회한 엔티티를 고쳐 저장하면 그 사이의 발송
 * 경로 선점이나 공급자 결과를 오래된 값으로 덮어쓸 수 있다.
 *
 * <p>같은 테이블을 매핑하는 두 엔티티가 테스트 H2 스키마(create-drop)를 함께 만들므로 공통 컬럼 정의는 core 매핑과 같게 둔다.
 */
@Entity(name = "AdminAlimtalkOutbox")
@Table(name = "alimtalk_outbox")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminAlimtalkOutbox extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "alimtalk_outbox_event_id")
    private Long alimtalkOutboxEventId;

    @Column(name = "alimtalk_id", nullable = false)
    private Long alimtalkId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private AdminAlimtalkStatus status;

    @Column(name = "message_id", length = 100)
    private String messageId;

    @Column(name = "provider_code", length = 32)
    private String providerCode;

    /** 공급자에 실제로 제출한 시각이다. */
    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;
}

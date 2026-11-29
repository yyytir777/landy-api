package com.landy.admin.domain.entity;

import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminAlimtalkRecipientType;
import com.landy.admin.domain.type.AdminAlimtalkTrigger;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 관리자 발송 이력 화면이 보는 alimtalks 행이다. 발송 요청과 회차·금액 기록은 사용자 경로와 배치가 소유하고 관리자는 읽기만 한다.
 *
 * <p>읽기 전용으로 고정해 오래된 인스턴스가 발송 경로의 회차·금액 기록을 덮어쓰지 못하게 한다. 이력 목록이 클라이언트 정렬을
 * 이 엔티티의 속성으로 그대로 적용하므로 속성 이름은 관리자 HTTP 계약이다. 바꾸지 않는다.
 *
 * <p>같은 테이블을 매핑하는 두 엔티티가 테스트 H2 스키마(create-drop)를 함께 만들므로 공통 컬럼 정의는 core 매핑과 같게 둔다.
 */
@Entity(name = "AdminAlimtalk")
@Table(name = "alimtalks")
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminAlimtalk extends AdminBaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "alimtalk_id")
    private Long alimtalkId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "recipient_type", nullable = false, length = 16)
    private AdminAlimtalkRecipientType recipientType;

    @Column(name = "recipient_id", nullable = false)
    private Long recipientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 16)
    private AdminAlimtalkType type;

    /** 귀속월이며 항상 1일로 저장된다. */
    @Column(name = "billing_month", nullable = false)
    private LocalDate billingMonth;

    @Column(name = "target_date", nullable = false)
    private LocalDate targetDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_source", nullable = false, length = 16)
    private AdminAlimtalkTrigger triggerSource;

    /** 발송 시점에 안내한 금액이다. */
    @Column(name = "amount", nullable = false)
    private Long amount;
}

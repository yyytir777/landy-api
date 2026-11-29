package com.landy.core.rental.alimtalk.domain.entity;

import java.time.LocalDate;
import java.time.YearMonth;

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
import com.landy.core.rental.alimtalk.domain.type.AlimtalkRecipientType;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkTrigger;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;

/**
 * 보내기로 한 알림톡 한 건이다. 실제 제출과 결과는 {@link AlimtalkOutboxEvent}가 소유한다.
 *
 * <p>수신자 이름·전화번호·세대 표기는 저장하지 않는다. 읽는 곳이 없는 개인정보를 이력에 복제하면 탈퇴·삭제 처리만
 * 무거워진다. 발송 건 추적은 {@code messageId}로 공급자 콘솔에서 한다.
 *
 * <p>{@code targetDate}는 "며칠자 발송인가"다. 배치가 같은 날짜로 재시작되면 목록을 처음부터 다시 읽으므로, 이 값이
 * 유니크 키에 들어가야 이미 보낸 세입자에게 다시 나가지 않는다.
 */
@Entity
@Table(name = "alimtalks")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Alimtalk extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "alimtalk_id")
    private Long alimtalkId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "recipient_type", nullable = false, length = 16)
    private AlimtalkRecipientType recipientType;

    @Column(name = "recipient_id", nullable = false)
    private Long recipientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 16)
    private AlimtalkType type;

    /** 귀속월이며 항상 1일로 저장한다. 후불 8월분의 납부일이 9월이어도 8월 1일이다. */
    @Column(name = "billing_month", nullable = false)
    private LocalDate billingMonth;

    @Column(name = "target_date", nullable = false)
    private LocalDate targetDate;

    /** 배치가 보냈는지 임대인이 눌러 보냈는지다. 유형에서 유추하지 않고 발송 시점에 기록한다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_source", nullable = false, length = 16)
    private AlimtalkTrigger triggerSource;

    /** 발송 시점에 안내한 금액이다. 이후 청구가 바뀌어도 "얼마라고 알렸는지"는 이 값이 소유한다. */
    @Column(name = "amount", nullable = false)
    private Long amount;

    private Alimtalk(
            Long userId,
            AlimtalkRecipientType recipientType,
            Long recipientId,
            AlimtalkType type,
            AlimtalkTrigger triggerSource,
            YearMonth billingMonth,
            LocalDate targetDate,
            long amount) {
        this.userId = userId;
        this.recipientType = recipientType;
        this.recipientId = recipientId;
        this.type = type;
        this.triggerSource = triggerSource;
        this.billingMonth = billingMonth.atDay(1);
        this.targetDate = targetDate;
        this.amount = amount;
    }

    /**
     * 세입자 대상 발송 한 건이다. 계기는 발송 경로가 정해 넘긴다. 임대인 요청은 MANUAL, 납부일 배치는 SCHEDULED다.
     * 어드민 이력이 이 값으로 자동·수동 발송을 나눠 보므로, 경로가 늘어나도 계기를 유형에서 유추하지 않는다.
     */
    public static Alimtalk toTenant(
            Long userId,
            Long tenantId,
            AlimtalkType type,
            AlimtalkTrigger triggerSource,
            YearMonth billingMonth,
            LocalDate targetDate,
            long amount) {
        return new Alimtalk(
                userId, AlimtalkRecipientType.TENANT, tenantId, type, triggerSource, billingMonth, targetDate, amount);
    }

    /** READY 준비 이후의 납부 변화를 반영해 실제 제출할 회차와 금액을 남긴다. */
    public void recordSubmission(YearMonth billingMonth, long amount) {
        this.billingMonth = billingMonth.atDay(1);
        this.amount = amount;
    }
}

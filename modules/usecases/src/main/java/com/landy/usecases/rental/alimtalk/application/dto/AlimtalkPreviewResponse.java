package com.landy.usecases.rental.alimtalk.application.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkBlockReason;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkStatus;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkType;

/**
 * 발송 전에 임대인이 확인하는 내용이다.
 *
 * <p>보낼 수 없는 경우에도 200으로 사유와 함께 내려간다. 버튼을 누른 뒤에 실패를 만나지 않게 하는 것이 이 API의 존재
 * 이유이기 때문이다.
 *
 * <p>{@code body}는 저장한 승인 원본의 본문·강조 문구·부가 문구·동작 정보를 발송과 같은 변수로 재현한다.
 * 세입자가 실제로 받는 문장은 카카오가 승인 템플릿으로 렌더링하므로, "발송과 같은 변수로 채웠다"까지 보장한다.
 */
public record AlimtalkPreviewResponse(
        ExternalAlimtalkType type,
        boolean sendable,
        ExternalAlimtalkBlockReason blockedReason,
        String billingMonth,
        Long amount,
        Integer daysOverdue,
        String phone,
        String body,
        /** 그 세입자의 가장 최근 발송 1건이다. 배치가 보낸 납부일 안내의 실패를 임대인이 알 수 있는 경로다. */
        LastSend lastSend,
        /** 실제 공급자 변수에 들어가는 공간·수신자 표기다. 템플릿에서 세대정보 변수를 사용하지 않으면 null이다. */
        String subject,
        /** OVERDUE의 모든 미납 회차이며 DUE 또는 발송 불가이면 빈 목록이다. */
        List<CoveredInstallment> coveredInstallments,
        /** 새 클라이언트는 확인한 제목·본문과 금액을 보장하기 위해 발송 요청에 그대로 보낸다. */
        String confirmationToken,
        /** 실제 공급자 요청에 들어가는 렌더링된 강조 제목이며 기본형은 null이다. */
        String title) {

    public AlimtalkPreviewResponse {
        coveredInstallments = List.copyOf(coveredInstallments);
    }

    public AlimtalkPreviewResponse(
            ExternalAlimtalkType type,
            boolean sendable,
            ExternalAlimtalkBlockReason blockedReason,
            String billingMonth,
            Long amount,
            Integer daysOverdue,
            String phone,
            String body,
            LastSend lastSend,
            String subject,
            List<CoveredInstallment> coveredInstallments,
            String confirmationToken) {
        this(
                type,
                sendable,
                blockedReason,
                billingMonth,
                amount,
                daysOverdue,
                phone,
                body,
                lastSend,
                subject,
                coveredInstallments,
                confirmationToken,
                null);
    }

    /** 기존 호출자의 필드 구성을 유지한다. */
    public AlimtalkPreviewResponse(
            ExternalAlimtalkType type,
            boolean sendable,
            ExternalAlimtalkBlockReason blockedReason,
            String billingMonth,
            Long amount,
            Integer daysOverdue,
            String phone,
            String body,
            LastSend lastSend) {
        this(
                type,
                sendable,
                blockedReason,
                billingMonth,
                amount,
                daysOverdue,
                phone,
                body,
                lastSend,
                null,
                List.of(),
                null,
                null);
    }

    public record CoveredInstallment(
            String billingMonth, LocalDate dueDate, long chargeAmount, long paidAmount, long remainingAmount) {

        public static CoveredInstallment of(
                String billingMonth, LocalDate dueDate, long chargeAmount, long paidAmount, long remainingAmount) {
            return new CoveredInstallment(billingMonth, dueDate, chargeAmount, paidAmount, remainingAmount);
        }
    }

    public record LastSend(ExternalAlimtalkType type, ExternalAlimtalkStatus status, LocalDateTime requestedAt) {

        public static LastSend of(ExternalAlimtalkType type, ExternalAlimtalkStatus status, LocalDateTime requestedAt) {
            return new LastSend(type, status, requestedAt);
        }
    }

    public static AlimtalkPreviewResponse of(
            ExternalAlimtalkType type,
            boolean sendable,
            ExternalAlimtalkBlockReason blockedReason,
            String billingMonth,
            Long amount,
            Integer daysOverdue,
            String phone,
            String body,
            LastSend lastSend) {
        return new AlimtalkPreviewResponse(
                type, sendable, blockedReason, billingMonth, amount, daysOverdue, phone, body, lastSend);
    }

    public static AlimtalkPreviewResponse of(
            ExternalAlimtalkType type,
            boolean sendable,
            ExternalAlimtalkBlockReason blockedReason,
            String billingMonth,
            Long amount,
            Integer daysOverdue,
            String phone,
            String body,
            LastSend lastSend,
            String subject,
            List<CoveredInstallment> coveredInstallments,
            String confirmationToken) {
        return new AlimtalkPreviewResponse(
                type,
                sendable,
                blockedReason,
                billingMonth,
                amount,
                daysOverdue,
                phone,
                body,
                lastSend,
                subject,
                coveredInstallments,
                confirmationToken);
    }

    public static AlimtalkPreviewResponse of(
            ExternalAlimtalkType type,
            boolean sendable,
            ExternalAlimtalkBlockReason blockedReason,
            String billingMonth,
            Long amount,
            Integer daysOverdue,
            String phone,
            String body,
            LastSend lastSend,
            String subject,
            List<CoveredInstallment> coveredInstallments,
            String confirmationToken,
            String title) {
        return new AlimtalkPreviewResponse(
                type,
                sendable,
                blockedReason,
                billingMonth,
                amount,
                daysOverdue,
                phone,
                body,
                lastSend,
                subject,
                coveredInstallments,
                confirmationToken,
                title);
    }
}

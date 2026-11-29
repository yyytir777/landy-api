package com.landy.batch.rental.alimtalk.implementation;

import java.time.LocalDate;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkCandidate;
import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkGenerationResult;
import com.landy.batch.rental.alimtalk.application.dto.PreparedDueAlimtalkUser;
import com.landy.core.global.infra.persistence.ConstraintViolationClassifier;
import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkTrigger;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.alimtalk.implementation.AlimtalkRecorder;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 임차인별 기록 트랜잭션을 호출하고, 고유 발송 키 중복과 실제 저장 실패를 구분한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class DueAlimtalkAppender {

    private static final String SEND_UNIQUE_CONSTRAINT = "ux_alimtalks_send";
    private final AlimtalkRecorder alimtalkRecorder;
    private final ConstraintViolationClassifier constraintViolationClassifier;
    private final DueAlimtalkEligibility dueAlimtalkEligibility;

    /** 저장 직전 사용자 단위 발송 자격을 다시 확인한 뒤 준비된 후보를 각각 기록하고 생성·제외·실패를 합산한다. */
    public DueAlimtalkGenerationResult appendPrepared(PreparedDueAlimtalkUser prepared) {
        if (prepared.candidates().isEmpty()) {
            return DueAlimtalkGenerationResult.empty();
        }
        if (!dueAlimtalkEligibility.canSendNow(prepared.userId(), prepared.targetDate())) {
            return DueAlimtalkGenerationResult.skippedCandidates(
                    prepared.candidates().size());
        }
        DueAlimtalkGenerationResult result = DueAlimtalkGenerationResult.empty();
        for (DueAlimtalkCandidate candidate : prepared.candidates()) {
            DueAlimtalkGenerationResult candidateResult = append(prepared.userId(), prepared.targetDate(), candidate);
            result = result.plus(candidateResult);
        }
        return result;
    }

    /** 임차인 한 명의 납부일 알림톡과 발송 요청을 별도 기록 단계에 맡긴다. 고유 발송 키 중복은 정상 제외로 처리하고 다른 저장 실패는 집계에 남긴다. */
    public DueAlimtalkGenerationResult append(Long userId, LocalDate targetDate, DueAlimtalkCandidate candidate) {
        try {
            Alimtalk scheduledAlimtalk = Alimtalk.toTenant(
                    userId,
                    candidate.tenantId(),
                    AlimtalkType.DUE,
                    AlimtalkTrigger.SCHEDULED,
                    candidate.billingMonth(),
                    targetDate,
                    candidate.amount());
            alimtalkRecorder.recordRequest(scheduledAlimtalk);
        } catch (DataIntegrityViolationException exception) {
            if (constraintViolationClassifier.matches(exception, SEND_UNIQUE_CONSTRAINT)) {
                return DueAlimtalkGenerationResult.skippedCandidate();
            }
            logFailure("record", userId, candidate.tenantId(), targetDate, exception);
            return DueAlimtalkGenerationResult.recordFailure();
        } catch (BusinessException exception) {
            if (exception.getErrorCode() == ErrorCode.USAGE_ALLOWANCE_EXHAUSTED) {
                log.info(
                        "납부일 알림톡 사용량 제외: userId={}, tenantId={}, reason={}",
                        userId,
                        candidate.tenantId(),
                        exception.getErrorCode());
                return DueAlimtalkGenerationResult.skippedCandidate();
            }
            if (exception.getErrorCode() == ErrorCode.SUBSCRIPTION_VERIFICATION_UNAVAILABLE) {
                log.warn(
                        "납부일 알림톡 구독 검증 지연: userId={}, tenantId={}, date={}, reason={}",
                        userId,
                        candidate.tenantId(),
                        targetDate,
                        exception.getErrorCode());
                return DueAlimtalkGenerationResult.recordFailure();
            }
            logFailure("record", userId, candidate.tenantId(), targetDate, exception);
            return DueAlimtalkGenerationResult.recordFailure();
        } catch (RuntimeException exception) {
            logFailure("record", userId, candidate.tenantId(), targetDate, exception);
            return DueAlimtalkGenerationResult.recordFailure();
        }
        return DueAlimtalkGenerationResult.createdCandidate();
    }

    /** 실패 항목을 추적할 내부 식별자와 예외 종류만 기록해 예외 메시지에 포함될 수 있는 전화번호·본문 노출을 피한다. */
    private void logFailure(
            String phase, Long userId, Long tenantId, LocalDate targetDate, RuntimeException exception) {
        // 공급자·검증 예외의 메시지에는 수신 번호나 본문이 담길 수 있어 타입과 내부 식별자만 남긴다.
        log.error(
                "납부일 알림톡 처리 실패: phase={}, date={}, userId={}, tenantId={}, exceptionType={}",
                phase,
                targetDate,
                userId,
                tenantId,
                exception.getClass().getSimpleName());
    }
}

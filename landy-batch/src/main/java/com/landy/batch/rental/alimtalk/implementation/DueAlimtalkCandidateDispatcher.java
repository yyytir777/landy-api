package com.landy.batch.rental.alimtalk.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkDispatchResult;
import com.landy.core.rental.alimtalk.application.message.AlimtalkMessage;
import com.landy.core.rental.alimtalk.application.message.AlimtalkResolution;
import com.landy.core.rental.alimtalk.application.message.AlimtalkTemplateView;
import com.landy.core.rental.alimtalk.application.send.AlimtalkAccountGate;
import com.landy.core.rental.alimtalk.application.send.AlimtalkGateway;
import com.landy.core.rental.alimtalk.application.send.AlimtalkSubmission;
import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkMessageFactory;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkTemplateProvider;
import com.landy.core.rental.alimtalk.implementation.send.AlimtalkDispatcher;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkRepository;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;

/** 저장된 후보를 현재 원천 데이터로 다시 검증해 제출하거나 종료한다. 유료 재전송 경계는 기존 선점 빈이 지킨다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class DueAlimtalkCandidateDispatcher {

    /** 발송 기한(대상일·마감 시각)이 지나 제출하지 않고 닫았다는 표시다. 어드민 이력에 그대로 보이므로 값을 바꾸지 않는다. */
    private static final String EXPIRED_PROVIDER_CODE = "EXPIRED";

    /** 생성 뒤 계정·임차인·템플릿·청구 자격이 사라져 제출하지 않고 닫았다는 표시다. 값을 바꾸지 않는다. */
    private static final String INELIGIBLE_PROVIDER_CODE = "INELIGIBLE";

    private final AlimtalkRepository alimtalkRepository;
    private final TenantRepository tenantRepository;
    private final AlimtalkAccountGate alimtalkAccountGate;
    private final TenantBillingDataLoader tenantBillingDataLoader;
    private final RoomNameResolver roomNameResolver;
    private final AlimtalkTemplateProvider alimtalkTemplateProvider;
    private final AlimtalkMessageFactory alimtalkMessageFactory;
    private final AlimtalkGateway alimtalkGateway;
    private final AlimtalkDispatcher alimtalkDispatcher;
    private final DueAlimtalkOutboxRecorder dueAlimtalkOutboxRecorder;
    private final Clock clock;

    @Value("${alimtalk.schedule.deadline:08:55}")
    private LocalTime deadline;

    /** 저장된 후보의 현재 발송 자격과 마감 시각을 재확인해 제출하거나 종료한다. 항목별 예외를 실패 집계로 돌려줘 다음 후보 처리를 계속할 수 있게 한다. */
    public DueAlimtalkDispatchResult dispatch(AlimtalkOutboxEvent outbox) {
        Alimtalk alimtalk = null;
        try {
            alimtalk = alimtalkRepository.findById(outbox.getAlimtalkId()).orElse(null);
            if (alimtalk == null || alimtalk.getDeletedAt() != null) {
                return discard(outbox, alimtalk, INELIGIBLE_PROVIDER_CODE, false);
            }
            if (!LocalDate.now(clock).equals(alimtalk.getTargetDate())
                    || LocalTime.now(clock).isAfter(deadline)) {
                return discard(outbox, alimtalk, EXPIRED_PROVIDER_CODE, true);
            }
            AlimtalkMessage message = refreshMessage(alimtalk);
            if (message == null) {
                return discard(outbox, alimtalk, INELIGIBLE_PROVIDER_CODE, false);
            }
            if (!alimtalkGateway.isConfigured()) {
                throw new IllegalStateException("알림톡 공급자 설정이 없습니다.");
            }
            // 청구 조회 중 마감에 도달할 수 있으므로 실제 제출 직전에 시간을 다시 확인한다.
            // 계정 설정은 refreshMessage가 이미 확인했다. 그 사이 토글이 바뀌는 경합까지는 막지 않는다.
            if (LocalTime.now(clock).isAfter(deadline) || !LocalDate.now(clock).equals(alimtalk.getTargetDate())) {
                return discard(outbox, alimtalk, EXPIRED_PROVIDER_CODE, true);
            }
            AlimtalkSubmission submission = alimtalkDispatcher.dispatch(outbox.getAlimtalkOutboxEventId(), message);
            if (submission.status() == AlimtalkStatus.SENT) {
                return new DueAlimtalkDispatchResult(1, 1, 0, 0);
            }
            log.error(
                    "납부일 알림톡 제출 미완료: date={}, userId={}, tenantId={}, outboxEventId={}, status={}",
                    alimtalk.getTargetDate(),
                    alimtalk.getUserId(),
                    alimtalk.getRecipientId(),
                    outbox.getAlimtalkOutboxEventId(),
                    submission.status());
        } catch (RuntimeException exception) {
            // 검증·공급자 예외의 메시지에는 전화번호나 본문이 담길 수 있어 타입과 내부 식별자만 남긴다.
            log.error(
                    "납부일 알림톡 발송 실패: userId={}, tenantId={}, outboxEventId={}, exceptionType={}",
                    alimtalk == null ? null : alimtalk.getUserId(),
                    alimtalk == null ? null : alimtalk.getRecipientId(),
                    outbox.getAlimtalkOutboxEventId(),
                    exception.getClass().getSimpleName());
        }
        return new DueAlimtalkDispatchResult(1, 0, 1, 0);
    }

    /** 아직 READY인 시도만 조건부 종결해 이미 선점된 발송을 덮어쓰지 않는다. 기한 초과를 실제로 종결한 경우에만 실패로 집계한다. */
    private DueAlimtalkDispatchResult discard(
            AlimtalkOutboxEvent outbox, Alimtalk alimtalk, String reason, boolean failure) {
        boolean discarded = dueAlimtalkOutboxRecorder.discardReady(outbox.getAlimtalkOutboxEventId(), reason);
        if (failure && discarded) {
            log.error(
                    "납부일 알림톡 발송 기한 경과: date={}, userId={}, tenantId={}, outboxEventId={}, reason={}",
                    alimtalk == null ? null : alimtalk.getTargetDate(),
                    alimtalk == null ? null : alimtalk.getUserId(),
                    alimtalk == null ? null : alimtalk.getRecipientId(),
                    outbox.getAlimtalkOutboxEventId(),
                    reason);
            return new DueAlimtalkDispatchResult(1, 0, 1, 0);
        }
        return new DueAlimtalkDispatchResult(1, 0, 0, 1);
    }

    /** 현재 계정·임차인·템플릿·청구 정보로 제출할 본문을 다시 만든다. 자격을 잃은 후보는 null로 제외하고 자기 outbox의 근거인 기존 이력은 중복 검사하지 않는다. */
    private AlimtalkMessage refreshMessage(Alimtalk alimtalk) {
        if (!alimtalkAccountGate.isSendingAllowed(alimtalk.getUserId())) {
            return null;
        }
        Tenant tenant = tenantRepository
                .findByTenantIdAndDeletedAtIsNull(alimtalk.getRecipientId())
                .orElse(null);
        if (tenant == null
                || !Objects.equals(alimtalk.getUserId(), tenant.getUserId())
                || !tenant.isDueAlimtalkEnabled()) {
            return null;
        }
        AlimtalkTemplateView template =
                alimtalkTemplateProvider.findSendable(alimtalk.getType()).orElse(null);
        if (template == null) {
            return null;
        }
        // 기존 이력 자체가 이 outbox의 근거이므로 생성 단계의 중복 이력 검사를 반복하지 않는다.
        String roomName = roomNameResolver.resolve(tenant.getRoomId());
        BillingData billingData = tenantBillingDataLoader.load(alimtalk.getUserId(), tenant);
        AlimtalkResolution messageResolution =
                alimtalkMessageFactory.createDue(template, tenant, roomName, billingData, alimtalk.getTargetDate());
        return messageResolution.message();
    }
}

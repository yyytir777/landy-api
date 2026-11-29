package com.landy.core.rental.alimtalk.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.alimtalk.application.TenantAlimtalkRequestedEvent;
import com.landy.core.rental.alimtalk.application.message.AlimtalkMessage;
import com.landy.core.rental.alimtalk.application.message.AlimtalkResolution;
import com.landy.core.rental.alimtalk.application.message.AlimtalkTemplateView;
import com.landy.core.rental.alimtalk.application.send.AlimtalkAccountGate;
import com.landy.core.rental.alimtalk.application.send.AlimtalkGateway;
import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkBlockReason;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkRecipientType;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkStatus;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkTrigger;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkConfirmation;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkMessageFactory;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkTemplateProvider;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkOutboxEventRepository;
import com.landy.core.rental.alimtalk.infra.persistence.AlimtalkRepository;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.alimtalk.application.dto.AlimtalkPreviewResponse;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.dto.SendOverdueAlimtalkResponse;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkBlockReason;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkStatus;
import com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkType;

/**
 * 임대인이 직접 확인하고 요청한 미납 알림톡의 미리보기와 발송을 담당한다.
 *
 * <p>요청을 저장하는 짧은 트랜잭션만 동기로 처리하고, 실제 제출은 커밋 후 비동기 이벤트에 맡긴다. 임대인이 확인하는
 * 것은 "보낼 의사"와 "보낼 내용"이지 접수 결과가 아니므로, 공급자 왕복을 응답 경로에 두지 않는다. 결과는 미리보기의
 * 최근 발송과 어드민 이력에서 확인한다.
 *
 * <p>같은 임차인에게 같은 유형을 같은 날 두 번 보내지 않는 것은 부분 유니크 인덱스가 보장한다. 공급자 응답이 불명확한
 * {@code UNKNOWN}뿐 아니라 확실한 미발송도 같은 날짜에는 재요청하지 않는다. 중복 방지의 기준은 요청 이력이다.
 *
 * <p>미리보기가 돌려준 기준 귀속월과 확인 식별값을 서버 재계산 결과와 비교한다. 새 클라이언트가 확인한
 * 전체 미납분의 내용이 바뀌었으면 다시 확인하도록 거절하고, 기존 클라이언트는 기준 귀속월 확인을 유지한다.
 */
@Component
@RequiredArgsConstructor
public class TenantAlimtalkManager {

    private final UsageAllowanceManager usageAllowanceManager;

    private final TenantRepository tenantRepository;
    private final AlimtalkAccountGate alimtalkAccountGate;
    private final AlimtalkRepository alimtalkRepository;
    private final AlimtalkOutboxEventRepository alimtalkOutboxEventRepository;
    private final AlimtalkRecorder alimtalkRecorder;
    private final TenantBillingDataLoader tenantBillingDataLoader;
    private final RoomNameResolver roomNameResolver;
    private final AlimtalkTemplateProvider alimtalkTemplateProvider;
    private final AlimtalkMessageFactory alimtalkMessageFactory;
    private final AlimtalkGateway alimtalkGateway;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final Clock clock;

    /**
     * 지금 보내면 어떤 내용이 나가는지, 못 보낸다면 왜인지 돌려준다.
     *
     * <p>발송과 같은 판정·같은 변수 맵을 쓴다. 미리보기 전용 조립 경로를 따로 두면 본 내용과 나간 내용이 갈라진다.
     * 수신 번호는 임대인이 소유한 자기 세입자 정보이고 임차인 상세 API가 이미 그대로 내려주므로 가리지 않는다.
     * 가리면 번호 형식 때문에 발송이 막힌 경우를 임대인이 확인할 수 없다.
     */
    @Transactional(readOnly = true)
    public AlimtalkPreviewResponse preview(Long userId, Long tenantId, ExternalAlimtalkType requestedType) {
        AlimtalkType type = AlimtalkContractMapper.toDomain(requestedType);
        Tenant tenant = getAccessibleTenant(userId, tenantId);
        LocalDate today = LocalDate.now(clock);
        AlimtalkResolution resolution = resolve(userId, tenant, type, today);

        AlimtalkBlockReason blockedReason = resolution.blockReason();
        AlimtalkMessage message = resolution.message();
        if (message != null && !alimtalkGateway.isConfigured()) {
            blockedReason = AlimtalkBlockReason.UNAVAILABLE;
            message = null;
        }
        if (message != null && alreadySent(message, today)) {
            blockedReason = AlimtalkBlockReason.ALREADY_SENT;
            message = null;
        }

        ExternalAlimtalkType responseType = AlimtalkContractMapper.toContract(type);
        ExternalAlimtalkBlockReason responseBlockReason = AlimtalkContractMapper.toContract(blockedReason);
        String billingMonth = message == null ? null : message.billingMonth().toString();
        AlimtalkPreviewResponse.LastSend lastSend = findLastSend(tenantId);
        List<AlimtalkPreviewResponse.CoveredInstallment> coveredInstallments = message == null
                ? List.of()
                : message.coveredInstallments().stream()
                        .map(installment -> AlimtalkPreviewResponse.CoveredInstallment.of(
                                installment.billingMonth().toString(),
                                installment.dueDate(),
                                installment.chargeAmount(),
                                installment.paidAmount(),
                                installment.remainingAmount()))
                        .toList();
        String confirmationToken = message == null ? null : AlimtalkConfirmation.token(message);
        return AlimtalkPreviewResponse.of(
                responseType,
                message != null,
                responseBlockReason,
                billingMonth,
                message == null ? null : message.amount(),
                message == null ? null : message.daysOverdue(),
                tenant.getPhone(),
                message == null ? null : message.previewBody(),
                lastSend,
                message == null ? null : message.variables().get("#{세대정보}"),
                coveredInstallments,
                confirmationToken,
                message == null ? null : message.title());
    }

    /**
     * 미납 알림톡을 지금 보낸다.
     *
     * <p>요청한 귀속월은 전체 미납분의 가장 오래된 회차와 비교한다. 확인 식별값이 있으면 수신자·템플릿·본문·
     * 전체 회차 금액까지 비교해, 임대인이 확인한 내용이 바뀐 경우 다시 미리보기를 확인하게 한다.
     *
     * <p>발송 실패도 예외가 아니라 응답의 상태로 돌려준다. 실패를 5xx로 만들면 임대인이 이력이 남았는지 알 수 없고,
     * 다시 누르면 유니크 제약에 막혀 복구할 방법이 사라진다.
     *
     * <p>실제 제출은 이 트랜잭션이 커밋된 뒤 {@code AFTER_COMMIT} 리스너가 맡는다. 외부 호출이 트랜잭션 안에 있으면
     * 공급자 왕복 내내 DB 커넥션과 임차인 잠금을 들고 있게 된다.
     */
    @Transactional
    public SendOverdueAlimtalkResponse sendOverdue(Long userId, Long tenantId, SendOverdueAlimtalkCommand command) {
        if (!alimtalkGateway.isConfigured()) {
            throw BusinessException.of(ErrorCode.ALIMTALK_UNAVAILABLE);
        }
        usageAllowanceManager.lockAccount(userId);
        LocalDate today = LocalDate.now(clock);
        Requested requested = request(userId, tenantId, command, today);
        com.landy.usecases.rental.alimtalk.application.type.ExternalAlimtalkStatus responseStatus =
                AlimtalkContractMapper.toContract(AlimtalkStatus.READY);

        return SendOverdueAlimtalkResponse.of(
                requested.alimtalkId(),
                // 응답 시점에는 아직 제출 전이다. PENDING은 제출했는데 결과를 모르는 상태를 뜻하므로,
                // 여기서 PENDING을 돌려주면 곧이어 미리보기가 보여주는 상태와 어긋난다.
                responseStatus,
                requested.message().billingMonth().toString(),
                requested.message().amount());
    }

    /** 임차인을 잠근 뒤 권한·현재 미납 회차·당일 중복을 검증하고 발송 이력과 outbox를 함께 기록한다. 커밋 후 처리할 이벤트도 같은 요청 안에서 발행한다. */
    private Requested request(Long userId, Long tenantId, SendOverdueAlimtalkCommand command, LocalDate today) {
        Tenant tenant = tenantRepository
                .findActiveByTenantIdForUpdate(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }
        AlimtalkResolution resolution = resolve(userId, tenant, AlimtalkType.OVERDUE, today);
        if (!resolution.isSendable()) {
            // USER_DISABLED는 서비스 미설정(503)이 아니라 임대인이 끈 상태다. 스스로 켜면 되는 일이라 422다.
            // 다만 기본 문구가 "이 임차인에게 보낼 수 없다"라 원인을 임차인 쪽으로 오인하게 만드므로,
            // 계정 설정이 원인일 때는 그 사실을 detail로 밝힌다. 503은 채널·자격 증명이 없는 운영 상태에만 쓴다.
            if (resolution.blockReason() == AlimtalkBlockReason.UNAVAILABLE) {
                throw BusinessException.of(ErrorCode.ALIMTALK_UNAVAILABLE);
            }
            if (resolution.blockReason() == AlimtalkBlockReason.USER_DISABLED) {
                throw BusinessException.of(ErrorCode.ALIMTALK_NOT_ELIGIBLE, "알림 설정에서 세입자 알림톡이 꺼져 있습니다.");
            }
            throw BusinessException.of(ErrorCode.ALIMTALK_NOT_ELIGIBLE);
        }
        AlimtalkMessage message = resolution.message();
        if (!message.billingMonth().equals(command.billingMonth())) {
            throw BusinessException.of(ErrorCode.ALIMTALK_NOT_ELIGIBLE);
        }
        if (command.confirmationToken() != null
                && !command.confirmationToken().equals(AlimtalkConfirmation.token(message))) {
            throw BusinessException.of(ErrorCode.ALIMTALK_NOT_ELIGIBLE, "고지서 내용이 변경되었습니다. 다시 확인해 주세요.");
        }
        // 같은 날 같은 세입자에게 두 번째 발송은 여기서 걸러 409를 명확히 돌려준다.
        // 최종 권위는 부분 유니크 인덱스이고, 이 검사는 정상 경로에서 제약 위반에 기대지 않기 위한 것이다.
        if (alreadySent(message, today)) {
            throw BusinessException.of(ErrorCode.ALIMTALK_ALREADY_SENT);
        }
        try {
            Alimtalk request = Alimtalk.toTenant(
                    userId,
                    tenantId,
                    AlimtalkType.OVERDUE,
                    AlimtalkTrigger.MANUAL,
                    message.billingMonth(),
                    today,
                    message.amount());
            // 이 요청 트랜잭션에 합류해 이력과 READY를 함께 저장한다. 커밋은 요청이 끝날 때 한 번이다.
            AlimtalkOutboxEvent outbox = alimtalkRecorder.recordRequest(request);
            // 커밋 이후에만 소비된다. 롤백되면 이력도 발송도 없다.
            applicationEventPublisher.publishEvent(
                    new TenantAlimtalkRequestedEvent(outbox.getAlimtalkOutboxEventId(), message));
            return new Requested(outbox.getAlimtalkId(), message);
        } catch (DataIntegrityViolationException exception) {
            throw BusinessException.of(ErrorCode.ALIMTALK_ALREADY_SENT);
        }
    }

    /**
     * 커밋 후 대기 중 달라진 자격·수신자·청구·본문은 제출 직전에 취소한다. 확인하지 않은 새 본문으로 교체하지 않는다.
     * 이미 기록한 자기 요청이므로 당일 중복 검사는 다시 하지 않는다. 외부 호출은 이 읽기 트랜잭션 밖에서 이뤄진다.
     */
    @Transactional(readOnly = true)
    public boolean isConfirmedMessageStillSendable(AlimtalkMessage confirmed) {
        Tenant tenant = tenantRepository
                .findByTenantIdAndDeletedAtIsNull(confirmed.tenantId())
                .orElse(null);
        if (tenant == null || !alimtalkGateway.isConfigured()) {
            return false;
        }
        AlimtalkResolution current = resolve(tenant.getUserId(), tenant, confirmed.type(), LocalDate.now(clock));
        return current.isSendable() && current.message().equals(confirmed);
    }

    /** 계정 설정·템플릿·청구 상태를 합쳐 발송 가능 여부와 문구를 결정한다. 수동 미납 안내에는 임차인의 납부일 자동 발송 토글을 적용하지 않는다. */
    private AlimtalkResolution resolve(Long userId, Tenant tenant, AlimtalkType type, LocalDate today) {
        // 계정 토글만 본다. 임차인별 dueAlimtalkEnabled는 "이 세입자에게 납부일 리마인더를 보낼까"이지
        // "이 세입자에게 알림톡을 보내도 되는가"가 아니다. 미납 안내는 임대인이 내용을 확인하고 직접 요청하는
        // 경로라 그 토글이 꺼져 있어도 보낼 수 있어야 한다. 여기에 임차인 게이트를 넣지 말 것.
        // 계정 토글이 꺼진 사유는 숨기지 않는다. 숨기면 "켰는데 왜 안 가지"가 되고, 임대인이 설정 화면에서
        // 스스로 켤 수 있는 상태다.
        if (!alimtalkAccountGate.isSendingAllowed(userId)) {
            return AlimtalkResolution.blocked(AlimtalkBlockReason.USER_DISABLED);
        }
        AlimtalkTemplateView template =
                alimtalkTemplateProvider.findSendable(type).orElse(null);
        if (template == null) {
            return AlimtalkResolution.blocked(AlimtalkBlockReason.UNAVAILABLE);
        }
        String roomName = roomNameResolver.resolve(tenant.getRoomId());
        BillingData billingData = tenantBillingDataLoader.load(userId, tenant);
        return type == AlimtalkType.DUE
                ? alimtalkMessageFactory.createDue(template, tenant, roomName, billingData, today)
                : alimtalkMessageFactory.createOverdue(template, tenant, roomName, billingData, today);
    }

    /**
     * 그 세입자에게 오늘 같은 종류를 이미 보냈는지다. 회차는 보지 않는다. 회차까지 키로 삼으면 보낸 회차가 완납돼 가장
     * 오래된 미정산이 다음 달로 옮겨갔을 때 같은 날 두 번째 고지서가 나간다. 독촉은 하루 한 번이면 충분하다.
     */
    private boolean alreadySent(AlimtalkMessage message, LocalDate today) {
        return alimtalkRepository.existsByRecipientTypeAndRecipientIdAndTypeAndTargetDateAndDeletedAtIsNull(
                AlimtalkRecipientType.TENANT, message.tenantId(), message.type(), today);
    }

    /** 미리보기에 보여줄 상태는 가장 최근 시도가 소유한다. 시도가 없으면 아직 제출 전(READY)이다. */
    private AlimtalkStatus latestStatus(Long alimtalkId) {
        return alimtalkOutboxEventRepository
                .findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(alimtalkId)
                .map(AlimtalkOutboxEvent::getStatus)
                .orElse(AlimtalkStatus.READY);
    }

    /** 가장 최근 발송 요청에 최신 outbox 상태를 결합해 미리보기에서 직전 발송 경과를 안내한다. */
    private AlimtalkPreviewResponse.LastSend findLastSend(Long tenantId) {
        Optional<Alimtalk> lastAlimtalk =
                alimtalkRepository.findFirstByRecipientTypeAndRecipientIdAndDeletedAtIsNullOrderByCreatedAtDesc(
                        AlimtalkRecipientType.TENANT, tenantId);
        return lastAlimtalk
                .map(alimtalk -> {
                    AlimtalkStatus status = latestStatus(alimtalk.getAlimtalkId());
                    ExternalAlimtalkType responseType = AlimtalkContractMapper.toContract(alimtalk.getType());
                    ExternalAlimtalkStatus responseStatus = AlimtalkContractMapper.toContract(status);
                    return AlimtalkPreviewResponse.LastSend.of(responseType, responseStatus, alimtalk.getCreatedAt());
                })
                .orElse(null);
    }

    /** 임차인의 활성 상태와 소유권을 확인해 다른 임대인의 청구 정보 조회나 발송 요청을 차단한다. */
    private Tenant getAccessibleTenant(Long userId, Long tenantId) {
        Tenant tenant = tenantRepository
                .findByTenantIdAndDeletedAtIsNull(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }
        return tenant;
    }

    private record Requested(Long alimtalkId, AlimtalkMessage message) {}
}

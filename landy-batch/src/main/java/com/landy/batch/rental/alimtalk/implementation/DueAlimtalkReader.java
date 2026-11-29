package com.landy.batch.rental.alimtalk.implementation;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkCandidate;
import com.landy.batch.rental.alimtalk.application.dto.PreparedDueAlimtalkUser;
import com.landy.batch.rental.alimtalk.infra.batch.persistence.DueAlimtalkHistoryRepository;
import com.landy.batch.rental.room.implementation.ActiveRoomNameReader;
import com.landy.core.rental.alimtalk.application.message.AlimtalkMessage;
import com.landy.core.rental.alimtalk.application.message.AlimtalkResolution;
import com.landy.core.rental.alimtalk.application.message.AlimtalkTemplateView;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkRecipientType;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkMessageFactory;
import com.landy.core.rental.alimtalk.implementation.message.AlimtalkTemplateProvider;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.implementation.OldestOutstandingBillingCalculator.BillingData;
import com.landy.core.rental.tenant.implementation.TenantBillingDataLoader;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;

/** 발송 창·계정 자격·현재 청구와 중복 이력으로 알림톡 후보를 읽는다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class DueAlimtalkReader {

    private final DueAlimtalkEligibility dueAlimtalkEligibility;
    private final TenantRepository tenantRepository;
    private final DueAlimtalkHistoryRepository dueAlimtalkHistoryRepository;
    private final TenantBillingDataLoader tenantBillingDataLoader;
    private final ActiveRoomNameReader activeRoomNameReader;
    private final AlimtalkTemplateProvider alimtalkTemplateProvider;
    private final AlimtalkMessageFactory alimtalkMessageFactory;
    /**
     * outbox 쓰기 없이 임대인별 청구 입력을 일괄 조회하고 임차인별 자격을 확인한다.
     *
     * <p>정상적인 대상 제외는 skipped, 데이터 오류는 preparationFailures에 남긴다. 공통 조회 자체의 실패는
     * 호출자인 processor가 사용자 단위로 격리한다. 미발송 오류를 정상 filter로 숨기지 않기 위해 실패 결과도 전달한다.
     */
    public PreparedDueAlimtalkUser prepareForUser(Long userId, LocalDate targetDate) {
        if (!dueAlimtalkEligibility.canSendNow(userId, targetDate)) {
            return PreparedDueAlimtalkUser.empty(userId, targetDate);
        }
        Optional<AlimtalkTemplateView> template = alimtalkTemplateProvider.findSendable(AlimtalkType.DUE);
        if (template.isEmpty()) {
            return PreparedDueAlimtalkUser.empty(userId, targetDate);
        }
        List<Tenant> tenants = tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId).stream()
                .filter(Tenant::isDueAlimtalkEnabled)
                .toList();
        if (tenants.isEmpty()) {
            return PreparedDueAlimtalkUser.empty(userId, targetDate);
        }

        List<Long> roomIds = tenants.stream().map(Tenant::getRoomId).toList();
        Map<Long, String> roomNames = activeRoomNameReader.readExisting(roomIds);
        Map<Long, BillingData> billingDataByTenant = tenantBillingDataLoader.loadAll(userId, tenants);
        List<Long> tenantIds = tenants.stream().map(Tenant::getTenantId).toList();
        Set<Long> handledTenantIds = Set.copyOf(dueAlimtalkHistoryRepository.findRecipientIds(
                AlimtalkRecipientType.TENANT, tenantIds, AlimtalkType.DUE, targetDate));

        List<DueAlimtalkCandidate> candidates = new ArrayList<>();
        long failures = 0;
        long skipped = 0;
        for (Tenant tenant : tenants) {
            if (handledTenantIds.contains(tenant.getTenantId())) {
                skipped++;
                continue;
            }
            try {
                if (!roomNames.containsKey(tenant.getRoomId())) {
                    throw new IllegalStateException("활성 임차인의 호실이 없습니다.");
                }
                AlimtalkResolution resolution = alimtalkMessageFactory.createDue(
                        template.get(),
                        tenant,
                        roomNames.get(tenant.getRoomId()),
                        billingDataByTenant.getOrDefault(tenant.getTenantId(), BillingData.empty()),
                        targetDate);
                if (resolution.isSendable()) {
                    AlimtalkMessage message = resolution.message();
                    candidates.add(
                            new DueAlimtalkCandidate(tenant.getTenantId(), message.billingMonth(), message.amount()));
                } else {
                    skipped++;
                    log.info(
                            "납부일 알림톡 대상 제외: date={}, tenantId={}, reason={}",
                            targetDate,
                            tenant.getTenantId(),
                            resolution.blockReason());
                }
            } catch (RuntimeException exception) {
                failures++;
                logFailure("prepare", userId, tenant.getTenantId(), targetDate, exception);
            }
        }
        return new PreparedDueAlimtalkUser(userId, targetDate, candidates, failures, skipped);
    }

    /** 준비 실패를 단계·날짜·내부 식별자·예외 종류로 남겨 수신 번호나 본문이 로그에 섞이지 않게 한다. */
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

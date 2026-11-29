package com.landy.core.rental.alimtalk.implementation;

import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkBulkResponse;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkResponse;

/**
 * 임대인이 정한 세입자별 납부일 알림톡 수신 설정을 저장한다.
 *
 * <p>설정값은 임차인의 등록·삭제 생명주기를 따르는 Tenant 속성으로 유지하고, 설정 변경 유스케이스는 알림톡이 소유한다.
 * 발송 자격이나 공급자 설정은 여기서 검사하지 않으며, 수동 미납 알림톡의 발송 여부에도 관여하지 않는다.
 */
@Component
@RequiredArgsConstructor
public class DueAlimtalkSettingsUpdater {

    private final TenantRepository tenantRepository;

    /**
     * 세입자 한 명의 납부일 알림톡 수신 설정을 바꾼다.
     *
     * <p>계약이 끝났거나 이번 회차 청구액이 0원이어도 막지 않는다. 이 API는 임대인의 의사만 저장하고, 실제로 보낼 수
     * 있는지는 발송 시점 판정이 단독으로 소유한다. 설정과 발송에 자격 판정이 두 벌 생기면 "켰는데 왜 안 가지"를 두 곳에서
     * 설명해야 한다.
     */
    @Transactional
    public TenantDueAlimtalkResponse updateDueAlimtalk(Long userId, Long tenantId, TenantDueAlimtalkCommand command) {
        Tenant tenant = tenantRepository
                .findActiveByTenantIdForUpdate(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }
        tenant.updateDueAlimtalkEnabled(command.dueAlimtalkEnabled());

        return new TenantDueAlimtalkResponse(tenant.getTenantId(), tenant.isDueAlimtalkEnabled());
    }

    /**
     * 등록된 모든 세입자의 납부일 알림톡 수신 설정을 한 번에 바꾼다.
     *
     * <p>대상은 그 임대인 소유의 삭제되지 않은 세입자 전부다. 계약 종료 여부로 거르지 않는다. 끝난 계약은 보낼 회차가
     * 없어 발송 시점에 자동으로 빠지므로, 여기서 한 번 더 거르면 화면의 토글 상태와 실제 저장값이 어긋난다.
     *
     * <p>이 호출 이후 새로 등록되는 세입자는 이 설정을 물려받지 않는다. 생성 시점에 함께 지정할 수 있다.
     *
     * <p>개인 임대인 규모에서 세입자 수가 작아 엔티티를 읽어 바꾼다. 벌크 UPDATE는 회원 탈퇴 정리에만 쓰는 예외다.
     * 계약 수정·탈퇴와 겹쳐 오래된 엔티티가 금액이나 삭제 상태를 덮지 않도록 개별 토글과 같은 행 잠금을 잡는다.
     */
    @Transactional
    public TenantDueAlimtalkBulkResponse updateAllDueAlimtalk(Long userId, TenantDueAlimtalkCommand command) {
        boolean enabled = Boolean.TRUE.equals(command.dueAlimtalkEnabled());
        List<Tenant> tenants = tenantRepository.findAllActiveByUserIdForUpdate(userId);
        int updatedCount = 0;
        for (Tenant tenant : tenants) {
            if (tenant.isDueAlimtalkEnabled() == enabled) {
                continue;
            }
            tenant.updateDueAlimtalkEnabled(enabled);
            updatedCount++;
        }

        return new TenantDueAlimtalkBulkResponse(enabled, updatedCount);
    }
}

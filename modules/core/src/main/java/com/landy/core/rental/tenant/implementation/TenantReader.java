package com.landy.core.rental.tenant.implementation;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.implementation.RoomManager;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.tenant.application.dto.TenantListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantRoomAvailabilityResponse;

@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class TenantReader {

    private static final LocalDate OPEN_ENDED_CONTRACT_END_DATE = LocalDate.of(9999, 12, 31);

    private final TenantRepository tenantRepository;
    private final PropertyRepository propertyRepository;
    private final RoomManager roomManager;
    private final RoomNameResolver roomNameResolver;
    private final TenantResponseAssembler tenantResponseAssembler;

    /** 본인 임차인을 최신 등록순으로 읽고 호실 표시명을 일괄 결합한다. 건물 필터가 있으면 먼저 해당 건물의 소유권을 검증한다. */
    public TenantListResponse getTenants(Long userId, Long propertyId) {
        List<Tenant> tenants;
        if (propertyId == null) {
            // 건물정보 없을 때
            // userId -> 모든 세입자조회 (최신순)
            tenants = tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId);
        } else {
            validatePropertyOwnership(userId, propertyId);
            // 건물정보 있을 때
            // (userId, propertyId) -> 건물 내 세입자조회 (최신순)
            tenants = tenantRepository.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByCreatedAtDesc(
                    userId, propertyId);
        }
        List<Long> roomIds = tenants.stream().map(Tenant::getRoomId).toList();
        Map<Long, String> roomNames = roomNameResolver.resolveAll(roomIds);
        List<TenantResponse> tenantResponses = tenants.stream()
                .map(tenant -> tenantResponseAssembler.toTenantResponse(tenant, roomNames.get(tenant.getRoomId())))
                .toList();

        return new TenantListResponse(tenantResponses);
    }

    /** 소유권이 확인된 임차인과 활성 호실 표시명을 결합해 상세 응답을 만든다. */
    public TenantResponse getTenant(Long userId, Long tenantId) {
        Tenant tenant = getAccessibleTenant(userId, tenantId);
        String roomName = roomNameResolver.resolve(tenant.getRoomId());
        return tenantResponseAssembler.toTenantResponse(tenant, roomName);
    }

    /** 계약 기간·대상 건물·제외할 자기 계약의 권한을 확인한 뒤 같은 호실의 기간 중복을 검사한다. 아직 없는 호실은 등록 가능한 것으로 안내한다. */
    public TenantRoomAvailabilityResponse getRoomAvailability(
            Long userId,
            Long propertyId,
            String roomNumber,
            LocalDate startDate,
            LocalDate endDate,
            Long excludeTenantId) {
        validateContractPeriod(startDate, endDate);
        Long targetPropertyId = resolveTargetProperty(userId, propertyId);
        if (excludeTenantId != null) {
            // 수정 화면에서는 현재 임차인의 기존 계약이 자기 자신과 겹치므로 중복 검사에서 제외한다.
            getAccessibleTenant(userId, excludeTenantId);
        }

        Optional<Room> activeRoom = roomManager.findActiveRoom(targetPropertyId, roomNumber);
        boolean available = activeRoom
                .map(room -> isRoomAvailable(room.getRoomId(), startDate, endDate, excludeTenantId))
                .orElse(true);
        return new TenantRoomAvailabilityResponse(available);
    }

    /** 임차인의 활성 상태와 소유권을 확인해 상세 조회와 계약 제외 검증에서 같은 접근 규칙을 사용한다. */
    private Tenant getAccessibleTenant(Long userId, Long tenantId) {
        Tenant tenant = tenantRepository
                .findByTenantIdAndDeletedAtIsNull(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }

        return tenant;
    }

    /** propertyId 미지정 시 가장 오래된 활성 건물에 배정한다. 마지막 건물 삭제 금지로 활성 건물은 항상 존재한다. */
    private Long resolveTargetProperty(Long userId, Long propertyId) {
        if (propertyId == null) {
            return propertyRepository
                    .findFirstByUserIdAndDeletedAtIsNullOrderByPropertyIdAsc(userId)
                    .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND))
                    .getPropertyId();
        }
        validatePropertyOwnership(userId, propertyId);
        return propertyId;
    }

    /** 건물별 임차인 조회나 호실 사용 가능 여부 확인에 앞서 건물 소유권을 검증한다. */
    private void validatePropertyOwnership(Long userId, Long propertyId) {
        Property property = propertyRepository
                .findByPropertyIdAndDeletedAtIsNull(propertyId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
        if (!Objects.equals(property.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
        }
    }

    /** 요청 기간과 겹치는 활성 계약이 없는지 조회한다. 수정 화면에서는 권한 확인된 자기 계약만 중복 대상에서 제외한다. */
    private boolean isRoomAvailable(Long roomId, LocalDate startDate, LocalDate endDate, Long excludeTenantId) {
        LocalDate normalizedEndDate = normalizeContractEndDate(endDate);
        if (excludeTenantId == null) {
            return tenantRepository
                    .findOverlappingTenantIds(roomId, startDate, normalizedEndDate)
                    .isEmpty();
        }
        return tenantRepository
                .findOverlappingTenantIdsExcluding(roomId, excludeTenantId, startDate, normalizedEndDate)
                .isEmpty();
    }

    /** 종료일이 시작일보다 앞선 계약 기간을 거부해 잘못된 조건으로 빈방 여부가 안내되지 않게 한다. */
    private void validateContractPeriod(LocalDate startDate, LocalDate endDate) {
        if (endDate != null && endDate.isBefore(startDate)) {
            throw BusinessException.of(ErrorCode.TENANT_CONTRACT_DATE_INVALID);
        }
    }

    /** 종료일 없는 계약을 공통의 먼 미래 날짜로 치환해 DB 기간 중복 조회에 사용할 수 있게 한다. */
    private LocalDate normalizeContractEndDate(LocalDate endDate) {
        return endDate == null ? OPEN_ENDED_CONTRACT_END_DATE : endDate;
    }
}

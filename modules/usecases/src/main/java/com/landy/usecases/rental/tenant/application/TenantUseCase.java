package com.landy.usecases.rental.tenant.application;

import java.time.LocalDate;

import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.TenantListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantNotificationCommand;
import com.landy.usecases.rental.tenant.application.dto.TenantNotificationResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantRoomAvailabilityResponse;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantResponse;

/** 본인 임차인과 계약의 조회·등록·수정·삭제 및 호실 사용 가능 여부와 알림 설정을 제공하는 공개 계약이다. */
public interface TenantUseCase {

    /** 본인 전체 또는 선택 건물의 임차인 목록 조회를 위임해 동일한 접근·표시 규칙을 적용한다. */
    TenantListResponse getTenants(Long userId, Long propertyId);

    /** 본인 소유 임차인의 상세 정보와 호실 표시 정보를 조회하도록 위임한다. */
    TenantResponse getTenant(Long userId, Long tenantId);

    /** 등록·수정 화면에서 요청 계약 기간의 호실 사용 가능 여부를 미리 확인한다. 수정 시 자기 계약을 제외할 수 있다. */
    TenantRoomAvailabilityResponse getRoomAvailability(
            Long userId,
            Long propertyId,
            String roomNumber,
            LocalDate startDate,
            LocalDate endDate,
            Long excludeTenantId);

    /** 임차인·호실·최초 청구 정책과 필요한 납부 이력 생성이 같은 등록 트랜잭션에 참여하도록 유스케이스를 구성한다. */
    Long createTenant(Long userId, CreateTenantCommand command);

    /** 인증 사용자를 소유자로 검증하는 공통 수정 작업에 command를 전달하고, 확정된 임차인·호실 정보로 응답을 조립한다. */
    UpdateTenantResponse updateTenant(Long userId, Long tenantId, UpdateTenantCommand command);

    /** 인증 사용자 소유의 계약만 삭제하고, 전용 주차 호실 정리와 청구·납부 이력 보존 규칙을 공통 삭제 작업에서 적용한다. */
    void deleteTenant(Long userId, Long tenantId);

    /** 해당 계약에 대해 임대인이 받을 알림의 켜짐 여부만 변경하는 별도 유스케이스를 제공한다. */
    TenantNotificationResponse updateTenantNotification(Long userId, Long tenantId, TenantNotificationCommand command);
}

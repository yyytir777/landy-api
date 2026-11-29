package com.landy.usecases.rental.tenant.application.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.landy.usecases.rental.tenant.application.type.ExternalTenantCollectionStatus;

/**
 * 임차인 한 명의 계약 전 기간 미정산 현황이다. 선택 월 하나를 계산하는 {@link TenantSummaryResponse}와 달리
 * 조회 월을 받지 않으며, 계약이 끝난 임차인에게 남은 연체도 그대로 담는다.
 */
public record TenantCollectionResponse(
        Long tenantId,
        LocalDateTime calculatedAt,
        /** 이월 연체를 최우선하는 임차인 단위 상태다. 회차별 상태와 달라질 수 있다. */
        ExternalTenantCollectionStatus status,
        /** 미정산 총액이며 {@code overdueAmount + unpaidAmount}와 같다. */
        Long outstandingAmount,
        Long overdueAmount,
        Long unpaidAmount,
        Integer outstandingMonthCount,
        /** 가장 오래된 미정산 회차의 납부 예정일부터 오늘까지 지난 일수다. 미정산이 없으면 생략된다. */
        Integer overdueDays,
        /** 오래된 귀속월 순으로 정렬된 미정산 회차다. */
        List<TenantOutstandingBilling> outstandingBillings) {}

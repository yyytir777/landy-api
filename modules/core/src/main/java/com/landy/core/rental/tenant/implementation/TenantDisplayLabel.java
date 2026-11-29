package com.landy.core.rental.tenant.implementation;

import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.type.ContractType;

/** 계약 유형에 맞춰 서버 알림의 위치·대상 문구를 조립한다. */
public final class TenantDisplayLabel {

    private TenantDisplayLabel() {}

    /** 주거·상가·기타·주차 계약에 맞는 공간 표현과 임차인 이름을 묶어 알림 문구에서 대상을 일관되게 표시한다. */
    public static String subject(Tenant tenant, String roomName) {
        return location(tenant, roomName) + " " + tenant.getName() + "님";
    }

    /** 이름을 별도 변수로 안내하는 승인 템플릿의 세대 정보에는 계약 유형에 맞는 공간만 넣는다. */
    public static String location(Tenant tenant, String roomName) {
        return tenant.isParkingContract()
                ? "주차"
                : tenant.getContractType() == ContractType.ROOM ? roomName + "호" : roomName;
    }

    /** 주차 계약은 주차비, 나머지는 임대료로 표현해 납부 알림의 청구 명칭을 계약 유형에 맞춘다. */
    public static String charge(Tenant tenant) {
        return tenant.isParkingContract() ? "주차비" : "임대료";
    }

    /**
     * 그 회차에 실제로 청구된 항목으로 문구를 고른다.
     *
     * <p>{@link #charge(Tenant)}와 달리 금액을 본다. 임대료 청구 라인은 금액이 0원이어도 항상 만들어지므로
     * 라인 유무로 고르면 임대료 없이 관리비만 있는 계약과 연 주기의 비앵커월에 "임대료"가 찍힌다.
     */
    public static String chargeSubject(Tenant tenant, long rentAmount, long maintenanceAmount) {
        if (tenant.isParkingContract()) {
            return "주차비";
        }
        if (rentAmount <= 0L && maintenanceAmount > 0L) {
            return "관리비";
        }
        if (rentAmount > 0L && maintenanceAmount > 0L) {
            return "임대료·관리비";
        }
        return "임대료";
    }
}

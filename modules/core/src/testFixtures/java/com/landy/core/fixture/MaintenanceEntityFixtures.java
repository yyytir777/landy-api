package com.landy.core.fixture;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.BeanUtils;

import com.landy.core.maintenance.domain.entity.MaintenanceQuote;
import com.landy.core.maintenance.domain.entity.MaintenanceRequest;
import com.landy.core.maintenance.domain.entity.MaintenanceVendor;
import com.landy.core.maintenance.domain.type.MaintenanceCategory;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteStatus;
import com.landy.core.maintenance.domain.type.MaintenanceQuoteType;
import com.landy.core.maintenance.domain.type.MaintenanceRequestStatus;
import com.landy.core.maintenance.domain.type.MaintenanceVendorStatus;

/**
 * 공개 경로 테스트가 운영자 기록 뒤의 저장 상태를 core 매핑에 직접 만든다. 운영 기록은 landy-admin이 소유하므로 core에는 전이
 * 메서드가 없고, 업체 원장은 운영자가 DB에 적재하므로 core에 생성 팩토리가 없다. DB 왕복 테스트는 이 값 대신 SQL로 행을 고친다.
 */
public final class MaintenanceEntityFixtures {

    private MaintenanceEntityFixtures() {}

    /** 저장 전 활성 업체를 만든다. 연락처·수집 원본 정보는 core가 매핑하지 않으므로 필요하면 SQL로 채운다. */
    public static MaintenanceVendor activeVendor(String name, List<MaintenanceCategory> categories) {
        return activeVendor(name, null, null, null, categories, null);
    }

    public static MaintenanceVendor activeVendor(
            String name,
            String address,
            Double latitude,
            Double longitude,
            List<MaintenanceCategory> categories,
            String serviceAreaDescription) {
        MaintenanceVendor vendor = BeanUtils.instantiateClass(MaintenanceVendor.class);
        FixtureReflectionSupport.setField(vendor, "name", name);
        FixtureReflectionSupport.setField(vendor, "address", address);
        FixtureReflectionSupport.setField(vendor, "latitude", latitude);
        FixtureReflectionSupport.setField(vendor, "longitude", longitude);
        FixtureReflectionSupport.setField(
                vendor, "categories", categories.stream().distinct().toList());
        FixtureReflectionSupport.setField(vendor, "serviceAreaDescription", serviceAreaDescription);
        FixtureReflectionSupport.setField(vendor, "status", MaintenanceVendorStatus.ACTIVE);
        return vendor;
    }

    /** 첫 업체 전달로 모집이 시작되어 48시간 공통 기한이 정해진 상태로 바꾼다. */
    public static MaintenanceRequest collecting(MaintenanceRequest request, LocalDateTime sentAt) {
        FixtureReflectionSupport.setField(request, "status", MaintenanceRequestStatus.COLLECTING);
        FixtureReflectionSupport.setField(request, "collectionStartedAt", sentAt);
        FixtureReflectionSupport.setField(request, "closesAt", sentAt.plusHours(48));
        return request;
    }

    /** 운영자가 정한 공통 기한을 둔다. 첫 전달 전 연장이나 기한 경과 상태를 만들 때 쓴다. */
    public static MaintenanceRequest closesAt(MaintenanceRequest request, LocalDateTime closesAt) {
        FixtureReflectionSupport.setField(request, "closesAt", closesAt);
        return request;
    }

    /** 업체에 실제로 전달해 회신을 기다리는 상태로 바꾼다. */
    public static MaintenanceQuote delivered(MaintenanceQuote quote, LocalDateTime sentAt) {
        FixtureReflectionSupport.setField(quote, "sentAt", sentAt);
        FixtureReflectionSupport.setField(quote, "status", MaintenanceQuoteStatus.WAITING);
        return quote;
    }

    /** 운영자가 받은 견적 회신을 기록한 상태로 바꾼다. 회신 기록은 처리 정보를 지운다. */
    public static MaintenanceQuote received(
            MaintenanceQuote quote,
            MaintenanceQuoteType quoteType,
            LocalDateTime respondedAt,
            Long minAmount,
            Long maxAmount,
            Boolean travelFeeIncluded,
            Long travelFeeMin,
            Long travelFeeMax,
            Boolean materialsFeeIncluded,
            Long materialsFeeMin,
            Long materialsFeeMax,
            List<LocalDate> availableDates) {
        responded(quote, MaintenanceQuoteStatus.RECEIVED, respondedAt);
        FixtureReflectionSupport.setField(quote, "quoteType", quoteType);
        FixtureReflectionSupport.setField(quote, "minAmount", minAmount);
        FixtureReflectionSupport.setField(quote, "maxAmount", maxAmount);
        FixtureReflectionSupport.setField(quote, "travelFeeIncluded", travelFeeIncluded);
        FixtureReflectionSupport.setField(quote, "travelFeeMin", travelFeeMin);
        FixtureReflectionSupport.setField(quote, "travelFeeMax", travelFeeMax);
        FixtureReflectionSupport.setField(quote, "materialsFeeIncluded", materialsFeeIncluded);
        FixtureReflectionSupport.setField(quote, "materialsFeeMin", materialsFeeMin);
        FixtureReflectionSupport.setField(quote, "materialsFeeMax", materialsFeeMax);
        FixtureReflectionSupport.setField(quote, "availableDates", List.copyOf(availableDates));
        return quote;
    }

    /** 운영자가 업체의 작업 불가 회신을 기록한 상태로 바꾼다. */
    public static MaintenanceQuote declined(MaintenanceQuote quote, LocalDateTime respondedAt, String declineReason) {
        responded(quote, MaintenanceQuoteStatus.DECLINED, respondedAt);
        FixtureReflectionSupport.setField(quote, "declineReason", declineReason);
        return quote;
    }

    private static void responded(MaintenanceQuote quote, MaintenanceQuoteStatus status, LocalDateTime respondedAt) {
        FixtureReflectionSupport.setField(quote, "status", status);
        FixtureReflectionSupport.setField(quote, "respondedAt", respondedAt);
        FixtureReflectionSupport.setField(quote, "recordedAt", respondedAt);
        FixtureReflectionSupport.setField(quote, "processingStatus", null);
        FixtureReflectionSupport.setField(quote, "processingReason", null);
        FixtureReflectionSupport.setField(quote, "processingUpdatedAt", null);
    }
}

package com.landy.usecases.rental.property.application;

import java.time.YearMonth;

import com.landy.usecases.rental.property.application.dto.CreatePropertyCommand;
import com.landy.usecases.rental.property.application.dto.CreatePropertyResponse;
import com.landy.usecases.rental.property.application.dto.PropertyListResponse;
import com.landy.usecases.rental.property.application.dto.PropertyResponse;
import com.landy.usecases.rental.property.application.dto.PropertySummaryResponse;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyCommand;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyResponse;

/** 본인 건물의 조회·등록·수정·삭제와 월별 수납 요약을 제공하는 공개 계약이다. */
public interface PropertyUseCase {

    /** 본인 소유 건물 목록을 조회하고 응답 DTO로 변환해 엔티티가 외부 계층으로 노출되지 않게 한다. */
    PropertyListResponse getProperties(Long userId);

    /** 소유권이 확인된 건물의 상세 정보만 응답으로 조립한다. */
    PropertyResponse getProperty(Long userId, Long propertyId);

    /** 건물 생성 작업을 트랜잭션으로 감싸고 후속 화면 이동에 필요한 새 건물 ID를 반환한다. */
    CreatePropertyResponse createProperty(Long userId, CreatePropertyCommand command);

    /** 인증 사용자 소유의 건물만 부분 수정한다. 생략한 이름·주소는 유지한다. */
    UpdatePropertyResponse updateProperty(Long userId, Long propertyId, UpdatePropertyCommand command);

    /** 인증 사용자 소유의 건물만 삭제하고, 마지막 건물·잔존 임차인 등의 삭제 제한을 공통 구현에서 적용한다. */
    void deleteProperty(Long userId, Long propertyId);

    /** 선택한 건물·귀속월의 수납 현황을 조회한다. 청구·이월 미납 계산은 전용 조회 작업에 맡긴다. */
    PropertySummaryResponse getPropertySummary(Long userId, Long propertyId, YearMonth billingMonth);
}

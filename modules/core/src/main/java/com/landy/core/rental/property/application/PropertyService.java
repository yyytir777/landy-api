package com.landy.core.rental.property.application;

import java.time.YearMonth;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.implementation.PropertyAppender;
import com.landy.core.rental.property.implementation.PropertyReader;
import com.landy.core.rental.property.implementation.PropertyRemover;
import com.landy.core.rental.property.implementation.PropertyResponseMapper;
import com.landy.core.rental.property.implementation.PropertySummaryReader;
import com.landy.core.rental.property.implementation.PropertyUpdater;
import com.landy.usecases.rental.property.application.PropertyUseCase;
import com.landy.usecases.rental.property.application.dto.CreatePropertyCommand;
import com.landy.usecases.rental.property.application.dto.CreatePropertyResponse;
import com.landy.usecases.rental.property.application.dto.PropertyListResponse;
import com.landy.usecases.rental.property.application.dto.PropertyResponse;
import com.landy.usecases.rental.property.application.dto.PropertySummaryResponse;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyCommand;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyResponse;

/** 건물의 조회·월별 수납 요약·관리를 조립한다. 조회는 읽기 전용, 변경은 명시한 쓰기 트랜잭션에서 수행한다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PropertyService implements PropertyUseCase {

    private final PropertyReader propertyReader;
    private final PropertyAppender propertyAppender;
    private final PropertyUpdater propertyUpdater;
    private final PropertyRemover propertyRemover;
    private final PropertySummaryReader propertySummaryReader;

    @Override
    public PropertyListResponse getProperties(Long userId) {
        List<Property> ownedProperties = propertyReader.listOwned(userId);
        List<PropertyResponse> propertyResponses = ownedProperties.stream()
                .map(PropertyResponseMapper::toPropertyResponse)
                .toList();

        return PropertyListResponse.of(propertyResponses);
    }

    @Override
    public PropertyResponse getProperty(Long userId, Long propertyId) {
        Property property = propertyReader.requireOwned(userId, propertyId);
        return PropertyResponseMapper.toPropertyResponse(property);
    }

    /** 건물 이름과 주소를 저장하고 생성된 식별자만 반환한다. */
    @Transactional
    @Override
    public CreatePropertyResponse createProperty(Long userId, CreatePropertyCommand command) {
        Property property = propertyAppender.append(userId, command);

        return PropertyResponseMapper.toCreatePropertyResponse(property);
    }

    /** 건물 이름과 주소를 수정한다. 주소가 있고 좌표가 없으면 커밋 후 비동기 이벤트가 좌표를 채운다. */
    @Transactional
    @Override
    public UpdatePropertyResponse updateProperty(Long userId, Long propertyId, UpdatePropertyCommand command) {
        Property updatedProperty = propertyUpdater.update(userId, propertyId, command);

        return PropertyResponseMapper.toUpdatePropertyResponse(updatedProperty);
    }

    @Transactional
    @Override
    public void deleteProperty(Long userId, Long propertyId) {
        propertyRemover.remove(userId, propertyId);
    }

    @Override
    public PropertySummaryResponse getPropertySummary(Long userId, Long propertyId, YearMonth billingMonth) {
        return propertySummaryReader.getPropertySummary(userId, propertyId, billingMonth);
    }
}

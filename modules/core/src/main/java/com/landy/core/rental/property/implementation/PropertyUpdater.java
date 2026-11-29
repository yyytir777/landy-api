package com.landy.core.rental.property.implementation;

import java.util.Objects;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.domain.event.PropertyGeocodingRequestedEvent;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyCommand;

@Component
@RequiredArgsConstructor
public class PropertyUpdater {

    private final PropertyRepository propertyRepository;
    private final ApplicationEventPublisher applicationEventPublisher;

    /** 소유자의 건물인지 확인한 뒤 건물 속성을 부분 수정한다. 생략한 주소는 유지하고 명시한 null은 제거한다. */
    @Transactional
    public Property update(Long userId, Long propertyId, UpdatePropertyCommand command) {
        Property property = load(propertyId);
        assertOwner(userId, property);
        property.update(command.name(), null);
        if (command.addressProvided()) property.replaceAddress(command.address());
        // 주소 변경은 replaceAddress가 기존 좌표를 비우므로 좌표 유무로 재조회 필요 여부를 판단한다.
        if (property.getAddress() != null && (property.getLatitude() == null || property.getLongitude() == null)) {
            applicationEventPublisher.publishEvent(
                    new PropertyGeocodingRequestedEvent(property.getPropertyId(), property.getAddress()));
        }
        return property;
    }

    /** 주소 변경과 비동기 좌표 UPDATE를 같은 행에서 직렬화해 이전 주소의 좌표가 남지 않게 한다. */
    private Property load(Long propertyId) {
        return propertyRepository
                .findActiveByPropertyIdForUpdate(propertyId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
    }

    /** 요청 소유자의 건물인지 확인해 타인 건물을 변경하지 않게 한다. */
    private void assertOwner(Long userId, Property property) {
        if (!Objects.equals(property.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
        }
    }
}

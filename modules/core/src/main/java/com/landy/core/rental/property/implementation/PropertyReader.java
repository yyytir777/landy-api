package com.landy.core.rental.property.implementation;

import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/** 활성 건물 조회와 소유권 확인을 같은 조회 경로에서 수행한다. */
@Component
@RequiredArgsConstructor
public class PropertyReader {

    private final PropertyRepository properties;

    /** 사용자가 관리할 수 있는 활성 건물만 이름순으로 읽어 목록의 표시 순서를 일정하게 한다. */
    public List<Property> listOwned(Long userId) {
        return properties.findAllByUserIdAndDeletedAtIsNullOrderByNameAsc(userId);
    }

    /** 건물의 존재·활성 상태·소유권을 함께 확인해 상세 조회의 접근 경계를 지킨다. */
    public Property requireOwned(Long userId, Long propertyId) {
        Property property = properties
                .findByPropertyIdAndDeletedAtIsNull(propertyId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
        if (!Objects.equals(property.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
        }
        return property;
    }
}

package com.landy.core.rental.property.implementation;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.domain.event.PropertyGeocodingRequestedEvent;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.usecases.rental.property.application.dto.CreatePropertyCommand;

/** 건물 생성과 가입 시 최초 건물 프로비저닝을 담당한다. 호출자의 쓰기 트랜잭션에 참여한다. */
@Component
@RequiredArgsConstructor
public class PropertyAppender {

    private final PropertyRepository propertyRepository;
    private final ApplicationEventPublisher events;

    /** 활성 건물이 없는 사용자에게만 초기 건물을 만들어 가입 후 임대 관리가 가능한 기본 대상을 마련한다. */
    @Transactional
    public void provisionInitialProperty(Long userId) {
        if (!propertyRepository.existsByUserIdAndDeletedAtIsNull(userId)) {
            Property initialProperty = Property.createInitial(userId);
            propertyRepository.save(initialProperty);
        }
    }

    /** 사용자 입력으로 새 건물을 만들고 저장한다. 인증 사용자 ID를 별도로 받아 건물 소유자를 요청 본문과 분리한다. */
    @Transactional
    public Property append(Long userId, CreatePropertyCommand command) {
        Property property = Property.create(userId, command.name(), command.address());
        Property saved = propertyRepository.save(property);
        if (saved.getAddress() != null) {
            events.publishEvent(new PropertyGeocodingRequestedEvent(saved.getPropertyId(), saved.getAddress()));
        }
        return saved;
    }
}

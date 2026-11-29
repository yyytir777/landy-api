package com.landy.core.rental.property.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;

@ExtendWith(MockitoExtension.class)
class PropertyAppenderTest {

    @Mock
    private PropertyRepository propertyRepository;

    @Test
    @DisplayName("초기 건물 프로비저닝은 활성 건물이 없을 때만 기본 건물을 생성한다")
    void provisionInitialPropertyCreatesDefaultOnlyWhenAbsent() {
        given(propertyRepository.existsByUserIdAndDeletedAtIsNull(1L)).willReturn(false);
        given(propertyRepository.save(any(Property.class))).willAnswer(invocation -> invocation.getArgument(0));

        new PropertyAppender(
                        propertyRepository,
                        org.mockito.Mockito.mock(org.springframework.context.ApplicationEventPublisher.class))
                .provisionInitialProperty(1L);

        ArgumentCaptor<Property> captor = ArgumentCaptor.forClass(Property.class);
        verify(propertyRepository).save(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo(1L);
        assertThat(captor.getValue().getName()).isEqualTo("내 건물");
    }

    @Test
    @DisplayName("초기 건물 프로비저닝은 활성 건물이 있으면 생성하지 않는다")
    void provisionInitialPropertySkipsWhenPropertyExists() {
        given(propertyRepository.existsByUserIdAndDeletedAtIsNull(1L)).willReturn(true);

        new PropertyAppender(
                        propertyRepository,
                        org.mockito.Mockito.mock(org.springframework.context.ApplicationEventPublisher.class))
                .provisionInitialProperty(1L);

        verify(propertyRepository, never()).save(any(Property.class));
    }
}

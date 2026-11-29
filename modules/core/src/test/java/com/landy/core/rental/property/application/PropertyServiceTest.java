package com.landy.core.rental.property.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.fixture.PropertyFixture;
import com.landy.core.rental.contact.implementation.ManagementContactPropertyCleaner;
import com.landy.core.rental.expense.implementation.RecurringExpenseManager;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.implementation.PropertyAppender;
import com.landy.core.rental.property.implementation.PropertyReader;
import com.landy.core.rental.property.implementation.PropertyRemover;
import com.landy.core.rental.property.implementation.PropertySummaryReader;
import com.landy.core.rental.property.implementation.PropertyUpdater;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.implementation.RoomManager;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyCommand;
import com.landy.usecases.rental.property.application.dto.UpdatePropertyResponse;

@ExtendWith(MockitoExtension.class)
class PropertyServiceTest {

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private RoomManager roomManager;

    private PropertyService propertyService() {
        return new PropertyService(
                new PropertyReader(propertyRepository),
                new PropertyAppender(
                        propertyRepository,
                        org.mockito.Mockito.mock(org.springframework.context.ApplicationEventPublisher.class)),
                new PropertyUpdater(
                        propertyRepository,
                        org.mockito.Mockito.mock(org.springframework.context.ApplicationEventPublisher.class)),
                new PropertyRemover(
                        propertyRepository,
                        tenantRepository,
                        roomManager,
                        java.time.Clock.systemUTC(),
                        org.mockito.Mockito.mock(RecurringExpenseManager.class),
                        org.mockito.Mockito.mock(ManagementContactPropertyCleaner.class)),
                org.mockito.Mockito.mock(PropertySummaryReader.class));
    }

    @Test
    @DisplayName("타인 소유 건물 조회 시 PROPERTY_FORBIDDEN 예외가 발생한다")
    void getPropertyThrowsForbiddenForOtherUsersProperty() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(2L))
                .willReturn(Optional.of(property(2L, 999L, "남의 건물")));

        assertThatThrownBy(() -> propertyService().getProperty(1L, 2L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_FORBIDDEN);
    }

    @Test
    @DisplayName("존재하지 않는 건물 조회 시 PROPERTY_NOT_FOUND 예외가 발생한다")
    void getPropertyThrowsNotFoundWhenMissing() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(2L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> propertyService().getProperty(1L, 2L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_NOT_FOUND);
    }

    @Test
    @DisplayName("건물 이름 수정 시 이름을 변경하고 변경된 값을 반환한다")
    void updatePropertyChangesName() {
        given(propertyRepository.findActiveByPropertyIdForUpdate(2L))
                .willReturn(Optional.of(property(2L, 1L, "역삼동 원룸", "서울 강남구 테헤란로 1")));

        UpdatePropertyResponse response =
                propertyService().updateProperty(1L, 2L, new UpdatePropertyCommand("역삼동 투룸", null));

        assertThat(response.name()).isEqualTo("역삼동 투룸");
        assertThat(response.address()).isEqualTo("서울 강남구 테헤란로 1");
    }

    @Test
    @DisplayName("건물 주소 수정 시 필수 이름과 새 주소를 반영한다")
    void updatePropertyChangesOnlyAddress() {
        Property property = property(2L, 1L, "역삼동 원룸");
        given(propertyRepository.findActiveByPropertyIdForUpdate(2L)).willReturn(Optional.of(property));

        UpdatePropertyResponse response =
                propertyService().updateProperty(1L, 2L, new UpdatePropertyCommand("역삼동 원룸", "서울 강남구 테헤란로 1"));

        assertThat(response.name()).isEqualTo("역삼동 원룸");
        assertThat(response.address()).isEqualTo("서울 강남구 테헤란로 1");
        assertThat(property.getName()).isEqualTo("역삼동 원룸");
        assertThat(property.getAddress()).isEqualTo("서울 강남구 테헤란로 1");
    }

    @Test
    @DisplayName("타인 소유 건물 수정은 기존 이름과 주소를 바꾸지 않고 거부한다")
    void updatePropertyRejectsOtherUsersPropertyWithoutMutation() {
        Property property = property(2L, 999L, "기존 이름", "기존 주소");
        given(propertyRepository.findActiveByPropertyIdForUpdate(2L)).willReturn(Optional.of(property));

        assertThatThrownBy(() -> propertyService().updateProperty(1L, 2L, new UpdatePropertyCommand("변경 이름", null)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_FORBIDDEN);
        assertThat(property.getName()).isEqualTo("기존 이름");
        assertThat(property.getAddress()).isEqualTo("기존 주소");
    }

    @Test
    @DisplayName("마지막 남은 건물은 비어 있어도 삭제할 수 없어 PROPERTY_LAST_UNDELETABLE 예외가 발생한다")
    void deletePropertyRejectsLastProperty() {
        given(propertyRepository.findActiveByPropertyIdForUpdate(1L)).willReturn(Optional.of(property(1L, 1L, "내 건물")));
        given(propertyRepository.existsByUserIdAndPropertyIdNotAndDeletedAtIsNull(1L, 1L))
                .willReturn(false);

        assertThatThrownBy(() -> propertyService().deleteProperty(1L, 1L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_LAST_UNDELETABLE);
    }

    @Test
    @DisplayName("활성 임차인이 있는 건물은 삭제할 수 없어 PROPERTY_HAS_TENANTS 예외가 발생한다")
    void deletePropertyRejectsPropertyWithTenants() {
        given(propertyRepository.findActiveByPropertyIdForUpdate(2L))
                .willReturn(Optional.of(property(2L, 1L, "역삼동 원룸")));
        given(propertyRepository.existsByUserIdAndPropertyIdNotAndDeletedAtIsNull(1L, 2L))
                .willReturn(true);
        given(tenantRepository.existsByPropertyIdAndDeletedAtIsNull(2L)).willReturn(true);

        assertThatThrownBy(() -> propertyService().deleteProperty(1L, 2L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_HAS_TENANTS);
    }

    @Test
    @DisplayName("임차인이 없고 다른 활성 건물이 남아 있으면 최초 건물도 soft delete된다")
    void deletePropertyMarksEmptyPropertyDeletedWhenAnotherRemains() {
        Property property = property(1L, 1L, "내 건물");
        given(propertyRepository.findActiveByPropertyIdForUpdate(1L)).willReturn(Optional.of(property));
        given(propertyRepository.existsByUserIdAndPropertyIdNotAndDeletedAtIsNull(1L, 1L))
                .willReturn(true);
        given(tenantRepository.existsByPropertyIdAndDeletedAtIsNull(1L)).willReturn(false);

        propertyService().deleteProperty(1L, 1L);

        assertThat(property.isDeleted()).isTrue();
        verify(propertyRepository).findActiveByPropertyIdForUpdate(1L);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "  새 주소  "})
    void explicitAddressInputIsNormalizedOrCleared(String address) {
        Property property = property(2L, 1L, "건물", "기존 주소");
        given(propertyRepository.findActiveByPropertyIdForUpdate(2L)).willReturn(Optional.of(property));
        var result = propertyService().updateProperty(1L, 2L, new UpdatePropertyCommand("건물", address, true));
        assertThat(result.address()).isEqualTo(address == null || address.isBlank() ? null : "새 주소");
    }

    private Property property(Long propertyId, Long userId, String name) {
        return property(propertyId, userId, name, null);
    }

    private Property property(Long propertyId, Long userId, String name, String address) {
        return PropertyFixture.builder()
                .propertyId(propertyId)
                .userId(userId)
                .name(name)
                .address(address)
                .build();
    }
}

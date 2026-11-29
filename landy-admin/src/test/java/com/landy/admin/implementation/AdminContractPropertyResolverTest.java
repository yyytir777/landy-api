package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.admin.application.dto.AdminContractPropertySelection;
import com.landy.admin.application.dto.AdminContractPropertyValues;
import com.landy.admin.domain.entity.AdminProperty;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminPropertyRepository;
import com.landy.admin.infra.persistence.AdminUserAccountRepository;

@ExtendWith(MockitoExtension.class)
class AdminContractPropertyResolverTest {

    @Mock
    private AdminPropertyRepository properties;

    @Mock
    private AdminUserAccountRepository users;

    @Test
    void omittedBuildingInputUsesTheSubmittedBuildingWithoutChangingIt() {
        assertThat(resolver().resolve(7L, 11L, null)).isEqualTo(11L);
        assertThat(resolver().resolve(7L, 11L, new AdminContractPropertySelection(null, null, null)))
                .isEqualTo(11L);
        verifyNoInteractions(properties, users);
    }

    @Test
    void selectedBuildingIsLockedAndAnExplicitNullAddressClearsIt() {
        AdminProperty property = AdminProperty.create(7L, "이전 이름", "이전 주소");
        given(properties.findActiveByPropertyIdForUpdate(12L)).willReturn(Optional.of(property));
        AdminContractPropertySelection selection =
                new AdminContractPropertySelection(12L, new AdminContractPropertyValues("새 이름", null), null);
        assertThat(resolver().resolve(7L, 11L, selection)).isEqualTo(12L);
        assertThat(property.getName()).isEqualTo("새 이름");
        assertThat(property.getAddress()).isNull();
        verify(properties, never()).save(any());
    }

    @Test
    void buildingUpdateWithoutSelectionUsesTheSubmittedBuilding() {
        AdminProperty property = AdminProperty.create(7L, "이전 이름", null);
        given(properties.findActiveByPropertyIdForUpdate(11L)).willReturn(Optional.of(property));
        assertThat(resolver()
                        .resolve(
                                7L,
                                11L,
                                new AdminContractPropertySelection(
                                        null, new AdminContractPropertyValues("새 이름", "새 주소"), null)))
                .isEqualTo(11L);
        assertThat(property.getAddress()).isEqualTo("새 주소");
    }

    @Test
    void newBuildingBelongsToTheDocumentOwner() {
        given(users.existsByUserIdAndDeletedAtIsNull(7L)).willReturn(true);
        given(properties.save(any())).willAnswer(invocation -> {
            AdminProperty property = invocation.getArgument(0);
            ReflectionTestUtils.setField(property, "propertyId", 12L);
            return property;
        });
        assertThat(resolver()
                        .resolve(
                                7L,
                                11L,
                                new AdminContractPropertySelection(
                                        null, null, new AdminContractPropertyValues("새 건물", "서울"))))
                .isEqualTo(12L);
        ArgumentCaptor<AdminProperty> property = ArgumentCaptor.forClass(AdminProperty.class);
        verify(properties).save(property.capture());
        assertThat(property.getValue().getUserId()).isEqualTo(7L);
        assertThat(property.getValue().getName()).isEqualTo("새 건물");
        assertThat(property.getValue().getAddress()).isEqualTo("서울");
    }

    @Test
    void propertyNamesUseUnicodeCodePointLengthAtTheDatabaseBoundary() {
        AdminProperty property = AdminProperty.create(7L, "기존", null);
        given(properties.findActiveByPropertyIdForUpdate(11L)).willReturn(Optional.of(property));
        String boundary = "🏠".repeat(255);
        resolver()
                .resolve(
                        7L,
                        11L,
                        new AdminContractPropertySelection(
                                null, new AdminContractPropertyValues(boundary, boundary), null));
        assertThat(property.getName()).isEqualTo(boundary);
        assertThatThrownBy(() -> resolver()
                        .resolve(
                                7L,
                                11L,
                                new AdminContractPropertySelection(
                                        null, new AdminContractPropertyValues(boundary + "🏠", null), null)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.INVALID_REQUEST);
    }

    @Test
    void foreignBuildingCannotBeChanged() {
        AdminProperty foreign = AdminProperty.create(8L, "타인 건물", "주소");
        given(properties.findActiveByPropertyIdForUpdate(12L)).willReturn(Optional.of(foreign));
        assertThatThrownBy(() -> resolver()
                        .resolve(
                                7L,
                                11L,
                                new AdminContractPropertySelection(
                                        12L, new AdminContractPropertyValues("변경 이름", null), null)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.PROPERTY_FORBIDDEN);
        assertThat(foreign.getName()).isEqualTo("타인 건물");
        assertThat(foreign.getAddress()).isEqualTo("주소");
    }

    @Test
    void deletedOrMissingBuildingAndDeletedOwnerAreRejected() {
        assertThatThrownBy(() -> resolver().resolve(7L, 11L, new AdminContractPropertySelection(12L, null, null)))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.PROPERTY_NOT_FOUND);
        assertThatThrownBy(() -> resolver()
                        .resolve(
                                7L,
                                11L,
                                new AdminContractPropertySelection(
                                        null, null, new AdminContractPropertyValues("새 건물", null))))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.USER_NOT_FOUND);
        verify(properties, never()).save(any());
    }

    @Test
    void conflictingPropertyInputsAreRejectedBeforeReadingOrWriting() {
        assertThatThrownBy(() -> resolver()
                        .resolve(
                                7L,
                                11L,
                                new AdminContractPropertySelection(
                                        12L, null, new AdminContractPropertyValues("새 건물", null))))
                .isInstanceOf(AdminException.class)
                .extracting("errorCode")
                .isEqualTo(AdminErrorCode.INVALID_REQUEST);
        verifyNoInteractions(properties, users);
    }

    private AdminContractPropertyResolver resolver() {
        return new AdminContractPropertyResolver(properties, users);
    }
}

package com.landy.core.rental.tenant.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.core.fixture.PropertyFixture;
import com.landy.core.fixture.RoomFixture;
import com.landy.core.fixture.TenantCommandFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.expense.implementation.RecurringExpenseManager;
import com.landy.core.rental.payment.implementation.PaymentManager;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.implementation.RoomManager;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.event.ContractAddedEvent;
import com.landy.core.rental.tenant.domain.event.ContractDeletedEvent;
import com.landy.core.rental.tenant.domain.type.BillingCycle;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.implementation.TenantBillingPolicyManager;
import com.landy.core.rental.tenant.implementation.TenantNotificationUpdater;
import com.landy.core.rental.tenant.implementation.TenantReader;
import com.landy.core.rental.tenant.implementation.TenantRegistrationManager;
import com.landy.core.rental.tenant.implementation.TenantRemover;
import com.landy.core.rental.tenant.implementation.TenantResponseAssembler;
import com.landy.core.rental.tenant.implementation.TenantUpdater;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.TenantListResponse;
import com.landy.usecases.rental.tenant.application.dto.TenantResponse;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

@ExtendWith(MockitoExtension.class)
class TenantServiceTest {

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private PaymentManager paymentManager;

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private TenantBillingPolicyManager tenantBillingPolicyManager;

    @Mock
    private RoomManager roomManager;

    @Mock
    private RoomNameResolver roomNameResolver;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Captor
    private ArgumentCaptor<Tenant> tenantCaptor;

    private TenantRegistrationManager tenantRegistrationManager() {
        return new TenantRegistrationManager(
                tenantRepository,
                propertyRepository,
                roomManager,
                paymentManager,
                tenantBillingPolicyManager,
                eventPublisher);
    }

    private TenantUpdater tenantUpdater() {
        return new TenantUpdater(
                tenantRepository, propertyRepository, roomManager, roomNameResolver, tenantBillingPolicyManager);
    }

    private TenantRemover tenantRemover() {
        return new TenantRemover(
                tenantRepository,
                roomRepository,
                java.time.Clock.systemUTC(),
                eventPublisher,
                org.mockito.Mockito.mock(RecurringExpenseManager.class));
    }

    private TenantService tenantService() {
        TenantResponseAssembler responses = new TenantResponseAssembler(tenantBillingPolicyManager);
        return new TenantService(
                new TenantReader(tenantRepository, propertyRepository, roomManager, roomNameResolver, responses),
                tenantRegistrationManager(),
                tenantUpdater(),
                tenantRemover(),
                new TenantNotificationUpdater(tenantRepository),
                responses);
    }

    @BeforeEach
    void defaultLatestBillingPolicyMonthIsAvailableForTenantResponses() {
        lenient()
                .when(tenantBillingPolicyManager.getLatestPolicyEffectiveMonth(any(Long.class)))
                .thenReturn(java.time.YearMonth.of(2026, 6));
    }

    @BeforeEach
    void defaultRoomResolutionReturnsRoomNamedAsRequested() {
        lenient()
                .when(propertyRepository.findActiveByPropertyIdForUpdate(any()))
                .thenAnswer(invocation -> Optional.of(property(invocation.getArgument(0), 1L)));
        // 임차인 생성·수정 경로는 항상 호실을 해석하므로, 요청된 이름 그대로의 호실을 돌려주는 기본 스텁을 둔다.
        lenient()
                .when(roomManager.findOrCreateRoom(any(), any(), any()))
                .thenAnswer(invocation -> RoomFixture.builder()
                        .roomId(77L)
                        .userId(invocation.getArgument(0))
                        .propertyId(invocation.getArgument(1))
                        .name(invocation.getArgument(2))
                        .build());
        lenient()
                .when(roomManager.findActiveRoom(any(), any()))
                .thenAnswer(invocation -> Optional.of(RoomFixture.builder()
                        .roomId(77L)
                        .propertyId(invocation.getArgument(0))
                        .name(invocation.getArgument(1))
                        .build()));
        lenient().when(roomNameResolver.resolve(any())).thenReturn("101");
        lenient().when(roomNameResolver.resolveAll(any())).thenAnswer(invocation -> {
            List<Long> roomIds = invocation.getArgument(0);
            return roomIds.stream().distinct().collect(java.util.stream.Collectors.toMap(id -> id, id -> "101"));
        });
    }

    @Test
    @DisplayName("타인 소유 건물의 호실 가용성은 확인할 수 없다")
    void getRoomAvailabilityRejectsOtherUsersProperty() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(2L)).willReturn(Optional.of(property(2L, 999L)));

        assertThatThrownBy(
                        () -> tenantService().getRoomAvailability(1L, 2L, "202", LocalDate.of(2026, 3, 22), null, null))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_FORBIDDEN);
    }

    @Test
    @DisplayName("타인 소유 임차인은 호실 가용성 확인에서 제외할 수 없다")
    void getRoomAvailabilityRejectsOtherUsersExcludedTenant() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(2L)).willReturn(Optional.of(property(2L, 1L)));
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant(10L, 999L)));

        assertThatThrownBy(
                        () -> tenantService().getRoomAvailability(1L, 2L, "202", LocalDate.of(2026, 3, 22), null, 10L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_FORBIDDEN);
    }

    @Test
    @DisplayName("음수 월세는 등록을 거절한다")
    void createTenantRejectsNegativeRentPrice() {
        CreateTenantCommand request = command(-1L, 0L, 0L, 5, LocalDate.of(2026, 6, 1), null, null);

        assertThatThrownBy(() -> tenantService().createTenant(1L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INVALID_REQUEST);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void createTenantSavesTenantWithCurrentUserAndDefaultNotification() {
        givenFallbackProperty(1L);
        givenSaveAssignsTenantId(10L);
        CreateTenantCommand request = command(
                500000L,
                0L,
                0L,
                5,
                ExternalBillingTiming.POSTPAID,
                ExternalBillingCycle.MONTHLY,
                LocalDate.of(2026, 6, 1),
                null,
                null);

        Long tenantId = tenantService().createTenant(1L, request);

        assertThat(tenantId).isEqualTo(10L);
        verify(tenantRepository).save(tenantCaptor.capture());
        Tenant saved = tenantCaptor.getValue();
        assertThat(saved.getUserId()).isEqualTo(1L);
        assertThat(saved.getRoomId()).isEqualTo(77L);
        assertThat(saved.getDepositAmount()).isZero();
        assertThat(saved.getBillingTiming()).isEqualTo(BillingTiming.POSTPAID);
        assertThat(saved.getNotifyEnabled()).isTrue();
        assertThat(saved.getStartDate()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(saved.getEndDate()).isNull();
        verify(eventPublisher).publishEvent(new ContractAddedEvent(10L, 1L, 1L, 77L, BillingCycle.MONTHLY, 500000L));
        verifyNoMoreInteractions(eventPublisher);
    }

    @Test
    @DisplayName("임차인 저장·flush와 청구 정책·납부 이력 초기화가 끝난 뒤 등록 이벤트를 한 번 발행한다")
    void createTenantPublishesEventAfterTenantAndInitialBillingAreCreated() {
        // propertyId 미지정(마지막 인자 null) → 가장 오래된 활성 건물(7) 배정 계약(docs/DOMAIN.md)도
        // 이벤트의 propertyId=7로 함께 고정한다. userId(1)와 구분되도록 7을 유지한다.
        givenFallbackProperty(7L);
        givenSaveAssignsTenantId(10L);
        CreateTenantCommand request = command(
                6000000L,
                0L,
                0L,
                3,
                com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming.PREPAID,
                com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle.ONE_TIME,
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 12, 31),
                null);

        tenantService().createTenant(1L, request);

        InOrder inOrder = inOrder(tenantRepository, tenantBillingPolicyManager, paymentManager, eventPublisher);
        inOrder.verify(tenantRepository).save(tenantCaptor.capture());
        inOrder.verify(tenantRepository).flush();
        inOrder.verify(tenantBillingPolicyManager).createInitialPolicy(tenantCaptor.getValue());
        inOrder.verify(paymentManager).createInitialPaymentHistory(1L, 10L);
        inOrder.verify(eventPublisher)
                .publishEvent(new ContractAddedEvent(10L, 1L, 7L, 77L, BillingCycle.ONE_TIME, 6000000L));
        verifyNoMoreInteractions(eventPublisher);
    }

    @Test
    @DisplayName("초기 청구 정책 생성이 실패하면 등록 이벤트를 발행하지 않는다")
    void createTenantDoesNotPublishEventWhenInitialPolicyFails() {
        givenFallbackProperty(1L);
        givenSaveAssignsTenantId(10L);
        IllegalStateException exception = new IllegalStateException("initial billing policy failed");
        doThrow(exception).when(tenantBillingPolicyManager).createInitialPolicy(any(Tenant.class));
        CreateTenantCommand request = command(500000L, null, 0L, 3, LocalDate.of(2026, 1, 1), null, null);

        assertThatThrownBy(() -> tenantService().createTenant(1L, request)).isSameAs(exception);

        verifyNoInteractions(paymentManager, eventPublisher);
    }

    @Test
    @DisplayName("초기 납부 이력 생성이 실패하면 등록 이벤트를 발행하지 않는다")
    void createTenantDoesNotPublishEventWhenInitialPaymentHistoryFails() {
        givenFallbackProperty(1L);
        givenSaveAssignsTenantId(10L);
        IllegalStateException exception = new IllegalStateException("initial payment history failed");
        doThrow(exception).when(paymentManager).createInitialPaymentHistory(1L, 10L);
        CreateTenantCommand request = command(500000L, null, 0L, 3, LocalDate.of(2026, 1, 1), null, null);

        assertThatThrownBy(() -> tenantService().createTenant(1L, request)).isSameAs(exception);

        verifyNoInteractions(eventPublisher);
    }

    @Test
    @DisplayName("propertyId 미지정 시 활성 건물이 하나도 없으면 PROPERTY_NOT_FOUND를 던진다")
    void createTenantWithoutAnyPropertyThrowsNotFound() {
        CreateTenantCommand request = defaultCommand(null);

        assertThatThrownBy(() -> tenantService().createTenant(1L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_NOT_FOUND);
        verify(propertyRepository, never()).save(any(Property.class));
        verify(tenantRepository, never()).save(any(Tenant.class));
    }

    @Test
    @DisplayName("propertyId를 지정해 생성하면 소유권 검증 후 해당 건물에 배정한다")
    void createTenantWithOwnedPropertyIdAssignsThatProperty() {
        given(propertyRepository.findActiveByPropertyIdForUpdate(2L)).willReturn(Optional.of(property(2L, 1L)));
        givenSaveAssignsTenantId(10L);
        CreateTenantCommand request =
                command(500000L, null, 10_000_000L, 5, LocalDate.of(2026, 6, 1), LocalDate.of(2027, 5, 31), 2L);

        tenantService().createTenant(1L, request);

        verify(tenantRepository).save(tenantCaptor.capture());
        assertThat(tenantCaptor.getValue().getPropertyId()).isEqualTo(2L);
        assertThat(tenantCaptor.getValue().getDepositAmount()).isEqualTo(10_000_000L);
        assertThat(tenantCaptor.getValue().getEndDate()).isEqualTo(LocalDate.of(2027, 5, 31));
    }

    @Test
    @DisplayName("타인 소유 건물을 지정해 생성하면 PROPERTY_FORBIDDEN을 던진다")
    void createTenantWithOtherUsersPropertyThrowsForbidden() {
        given(propertyRepository.findActiveByPropertyIdForUpdate(2L)).willReturn(Optional.of(property(2L, 999L)));
        CreateTenantCommand request = defaultCommand(2L);

        assertThatThrownBy(() -> tenantService().createTenant(1L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_FORBIDDEN);
    }

    @Test
    @DisplayName("존재하지 않는 건물을 지정해 생성하면 PROPERTY_NOT_FOUND를 던진다")
    void createTenantWithMissingPropertyThrowsNotFound() {
        given(propertyRepository.findActiveByPropertyIdForUpdate(2L)).willReturn(Optional.empty());
        CreateTenantCommand request = defaultCommand(2L);

        assertThatThrownBy(() -> tenantService().createTenant(1L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_NOT_FOUND);
    }

    @Test
    @DisplayName("이전 계약 종료일과 신규 계약 시작일이 같으면 양끝 포함 중복으로 생성할 수 없다")
    void createTenantRejectsSameDayInclusiveContractOverlap() {
        givenFallbackProperty(1L);
        given(tenantRepository.findOverlappingTenantIds(77L, LocalDate.of(2026, 3, 15), LocalDate.of(2026, 7, 31)))
                .willReturn(List.of(9L));
        CreateTenantCommand request =
                command(400000L, null, 0L, 25, LocalDate.of(2026, 3, 15), LocalDate.of(2026, 7, 31), null);

        assertThatThrownBy(() -> tenantService().createTenant(1L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
    }

    @Test
    void approvedContractOverlapPreservesDatesAndInitialBilling() {
        givenFallbackProperty(1L);
        givenSaveAssignsTenantId(10L);
        CreateTenantCommand base = defaultCommand(null);
        CreateTenantCommand approved = new CreateTenantCommand(
                base.name(),
                base.roomNumber(),
                base.phone(),
                base.rentPrice(),
                base.maintenanceFee(),
                base.depositAmount(),
                base.paymentDay(),
                base.billingTiming(),
                base.rentBillingCycle(),
                base.startDate(),
                base.endDate(),
                base.notifyEnabled(),
                base.propertyId(),
                base.contractType(),
                base.parkingEnabled(),
                base.vehicleNumber(),
                base.dueAlimtalkEnabled(),
                true);

        assertThat(tenantService().createTenant(1L, approved)).isEqualTo(10L);
        verify(tenantRepository, never()).findOverlappingTenantIds(any(), any(), any());
        verify(tenantRepository).save(tenantCaptor.capture());
        assertThat(tenantCaptor.getValue().getStartDate()).isEqualTo(base.startDate());
        assertThat(tenantCaptor.getValue().getEndDate()).isEqualTo(base.endDate());
        verify(tenantBillingPolicyManager).createInitialPolicy(tenantCaptor.getValue());
        verify(paymentManager).createInitialPaymentHistory(1L, 10L);
        verify(eventPublisher).publishEvent(any(ContractAddedEvent.class));
    }

    @Test
    void approvedOverlapDoesNotBypassInvalidPeriodOrPropertyOwnership() {
        CreateTenantCommand base = defaultCommand(2L);
        CreateTenantCommand approved = new CreateTenantCommand(
                base.name(),
                base.roomNumber(),
                base.phone(),
                base.rentPrice(),
                base.maintenanceFee(),
                base.depositAmount(),
                base.paymentDay(),
                base.billingTiming(),
                base.rentBillingCycle(),
                base.startDate(),
                base.startDate().minusDays(1),
                base.notifyEnabled(),
                base.propertyId(),
                base.contractType(),
                base.parkingEnabled(),
                base.vehicleNumber(),
                base.dueAlimtalkEnabled(),
                true);
        CreateTenantCommand invalidPeriodRequest = approved;
        assertThatThrownBy(() -> tenantService().createTenant(1L, invalidPeriodRequest))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_CONTRACT_DATE_INVALID);
        verifyNoInteractions(tenantRepository);
        approved = new CreateTenantCommand(
                base.name(),
                base.roomNumber(),
                base.phone(),
                base.rentPrice(),
                base.maintenanceFee(),
                base.depositAmount(),
                base.paymentDay(),
                base.billingTiming(),
                base.rentBillingCycle(),
                base.startDate(),
                base.endDate(),
                base.notifyEnabled(),
                base.propertyId(),
                base.contractType(),
                base.parkingEnabled(),
                base.vehicleNumber(),
                base.dueAlimtalkEnabled(),
                true);
        CreateTenantCommand ownershipRequest = approved;
        given(propertyRepository.findActiveByPropertyIdForUpdate(2L)).willReturn(Optional.of(property(2L, 999L)));
        assertThatThrownBy(() -> tenantService().createTenant(1L, ownershipRequest))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_FORBIDDEN);
    }

    @Test
    @DisplayName("호실 유니크 인덱스와 무관한 저장 오류는 그대로 전파한다")
    void createTenantRethrowsUnrelatedIntegrityViolation() {
        givenFallbackProperty(1L);
        givenSaveAssignsTenantId(10L);
        DataIntegrityViolationException exception = new DataIntegrityViolationException("tenants_not_null");
        doThrow(exception).when(tenantRepository).flush();
        CreateTenantCommand request = defaultCommand(null);

        assertThatThrownBy(() -> tenantService().createTenant(1L, request)).isSameAs(exception);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    @DisplayName("같은 달에 교체된 같은 호실의 비중첩 계약을 목록에 모두 유지한다")
    void getTenantsReturnsSameMonthNonOverlappingContractsForSameRoom() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(1L)).willReturn(Optional.of(property(1L, 1L)));
        given(tenantRepository.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByCreatedAtDesc(1L, 1L))
                .willReturn(List.of(
                        TenantFixture.builder()
                                .tenantId(11L)
                                .userId(1L)
                                .propertyId(1L)
                                .roomId(77L)
                                .startDate(LocalDate.of(2026, 3, 22))
                                .build(),
                        TenantFixture.builder()
                                .tenantId(10L)
                                .userId(1L)
                                .propertyId(1L)
                                .roomId(77L)
                                .startDate(LocalDate.of(2026, 1, 1))
                                .endDate(LocalDate.of(2026, 3, 15))
                                .build()));

        given(roomNameResolver.resolveAll(List.of(77L, 77L))).willReturn(Map.of(77L, "202"));

        TenantListResponse response = tenantService().getTenants(1L, 1L);

        assertThat(response.items()).extracting(TenantResponse::tenantId).containsExactly(11L, 10L);
        assertThat(response.items()).extracting(TenantResponse::roomNumber).containsOnly("202");
    }

    @Test
    @DisplayName("타인 소유 건물로 필터 조회하면 PROPERTY_FORBIDDEN을 던진다")
    void getTenantsByOtherUsersPropertyThrowsForbidden() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(2L)).willReturn(Optional.of(property(2L, 999L)));

        assertThatThrownBy(() -> tenantService().getTenants(1L, 2L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_FORBIDDEN);
    }

    @Test
    @DisplayName("PATCH에서 종료일 명령을 생략하면 기존 계약 종료일을 유지한다")
    void updateTenantChangesOnlyProvidedFields() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        UpdateTenantCommand request = TenantCommandFixture.update(
                null, "202", "010-9999-8888", 550000L, null, 12_000_000L, null, null, null, false, false, null);

        UpdateTenantResponse response = tenantService().updateTenant(1L, 10L, request);

        assertThat(response.tenantId()).isEqualTo(10L);
        assertThat(response.name()).isEqualTo("홍길동");
        assertThat(response.roomNumber()).isEqualTo("202");
        assertThat(response.phone()).isEqualTo("010-9999-8888");
        assertThat(response.rentPrice()).isEqualTo(550000L);
        assertThat(response.depositAmount()).isEqualTo(12_000_000L);
        assertThat(response.paymentDay()).isEqualTo(5);
        assertThat(response.startDate()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(response.endDate()).isEqualTo(LocalDate.of(2027, 5, 31));
        assertThat(response.notifyEnabled()).isFalse();
        assertThat(tenant.getEndDate()).isEqualTo(LocalDate.of(2027, 5, 31));
        verify(tenantRepository)
                .findOverlappingTenantIdsExcluding(77L, 10L, LocalDate.of(2026, 6, 1), LocalDate.of(2027, 5, 31));
    }

    @Test
    @DisplayName("room/property 미지정 PATCH는 기존 roomId와 propertyId를 유지한다")
    void updateTenantWithoutRoomOrPropertyKeepsExistingAssignment() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .propertyId(3L)
                .roomId(91L)
                .startDate(LocalDate.of(2026, 6, 1))
                .endDate(LocalDate.of(2027, 5, 31))
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(roomNameResolver.resolve(91L)).willReturn("302");
        UpdateTenantCommand request = TenantCommandFixture.update(
                null, null, "010-9999-8888", null, null, null, null, null, null, false, null, null);

        UpdateTenantResponse response = tenantService().updateTenant(1L, 10L, request);

        assertThat(response.propertyId()).isEqualTo(3L);
        assertThat(response.roomId()).isEqualTo(91L);
        assertThat(response.roomNumber()).isEqualTo("302");
        assertThat(tenant.getPropertyId()).isEqualTo(3L);
        assertThat(tenant.getRoomId()).isEqualTo(91L);
        verify(roomManager, never()).findOrCreateRoom(any(), any(), any());
        verify(propertyRepository, never()).findByPropertyIdAndDeletedAtIsNull(any());
        verify(tenantRepository, never()).findOverlappingTenantIdsExcluding(any(), any(), any(), any());
    }

    @Test
    @DisplayName("전체 PATCH가 기존 청구 조건과 같으면 청구 조건 이력을 다시 만들지 않는다")
    void updateTenantDoesNotUpdateBillingPolicyWhenFullPatchKeepsBillingValues() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(propertyRepository.findActiveByPropertyIdForUpdate(1L)).willReturn(Optional.of(property(1L, 1L)));
        UpdateTenantCommand request = TenantCommandFixture.update(
                "홍길동",
                "101",
                "010-1234-5678",
                500_000L,
                0L,
                0L,
                5,
                LocalDate.of(2026, 6, 1),
                LocalDate.of(2027, 5, 31),
                false,
                true,
                1L);

        tenantService().updateTenant(1L, 10L, request);

        verify(tenantBillingPolicyManager, never()).updateBillingPolicy(any(), any(), any(), any());
    }

    @Test
    @DisplayName("전체 PATCH에서 관리비를 생략하고 월세·납부일이 같으면 청구 조건 이력을 만들지 않는다")
    void fullPatchWithOmittedMaintenanceFeeDoesNotUpdateBillingPolicy() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        UpdateTenantCommand request = TenantCommandFixture.update(
                "홍길동",
                "101",
                "010-1234-5678",
                500_000L,
                null,
                0L,
                5,
                LocalDate.of(2026, 6, 1),
                LocalDate.of(2027, 5, 31),
                false,
                null,
                null);

        tenantUpdater().update(1L, 10L, request);

        verify(tenantBillingPolicyManager, never()).updateBillingPolicy(any(), any(), any(), any());
    }

    @Test
    @DisplayName("전체 PATCH에서 관리비가 바뀌면 새 청구 조건 이력을 만든다")
    void updateTenantUpdatesBillingPolicyWhenFullPatchChangesMaintenanceFee() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(propertyRepository.findActiveByPropertyIdForUpdate(1L)).willReturn(Optional.of(property(1L, 1L)));
        UpdateTenantCommand request = TenantCommandFixture.update(
                "홍길동",
                "101",
                "010-1234-5678",
                500_000L,
                10_000L,
                0L,
                5,
                LocalDate.of(2026, 6, 1),
                LocalDate.of(2027, 5, 31),
                false,
                true,
                1L);

        tenantService().updateTenant(1L, 10L, request);

        verify(tenantBillingPolicyManager).updateBillingPolicy(tenant, 500_000L, 10_000L, 5);
    }

    @Test
    @DisplayName("후불 계약의 다른 청구 조건을 수정해도 청구 시점을 유지한다")
    void updateTenantPreservesPostpaidWhenOtherBillingConditionChanges() {
        Tenant tenant = TenantFixture.builder()
                .tenantId(10L)
                .userId(1L)
                .roomId(77L)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 6, 1))
                .endDate(LocalDate.of(2027, 5, 31))
                .build();
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        UpdateTenantCommand request =
                TenantCommandFixture.update(null, null, null, null, 10_000L, null, null, null, null, false, null, null);

        UpdateTenantResponse response = tenantService().updateTenant(1L, 10L, request);

        assertThat(response.billingTiming()).isEqualTo(ExternalBillingTiming.POSTPAID);
        assertThat(tenant.getBillingTiming()).isEqualTo(BillingTiming.POSTPAID);
        verify(tenantBillingPolicyManager).updateBillingPolicy(tenant, 500_000L, 10_000L, 5);
    }

    @Test
    @DisplayName("납부일만 바꿔도 새 청구 조건 이력을 만든다")
    void paymentDayOnlyPatchUpdatesBillingPolicy() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        UpdateTenantCommand request =
                TenantCommandFixture.update(null, null, null, 500_000L, null, 0L, 10, null, null, false, null, null);

        tenantUpdater().update(1L, 10L, request);

        verify(tenantBillingPolicyManager).updateBillingPolicy(tenant, 500_000L, 0L, 10);
    }

    @Test
    @DisplayName("PATCH에서 새 계약 시작일·종료일을 지정하면 해당 날짜로 변경한다")
    void updateTenantChangesContractPeriod() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        UpdateTenantCommand request = TenantCommandFixture.update(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                LocalDate.of(2026, 7, 1),
                LocalDate.of(2028, 5, 31),
                false,
                null,
                null);

        UpdateTenantResponse response = tenantService().updateTenant(1L, 10L, request);

        assertThat(response.startDate()).isEqualTo(LocalDate.of(2026, 7, 1));
        assertThat(response.endDate()).isEqualTo(LocalDate.of(2028, 5, 31));
        assertThat(tenant.getStartDate()).isEqualTo(LocalDate.of(2026, 7, 1));
        assertThat(tenant.getEndDate()).isEqualTo(LocalDate.of(2028, 5, 31));
        verify(tenantRepository)
                .findOverlappingTenantIdsExcluding(1L, 10L, LocalDate.of(2026, 7, 1), LocalDate.of(2028, 5, 31));
        verify(roomManager, never()).findOrCreateRoom(any(), any(), any());
    }

    @Test
    @DisplayName("PATCH에서 계약 종료일 삭제를 명시하면 종료일 없는 계약으로 변경한다")
    void updateTenantClearsEndDate() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        UpdateTenantCommand request =
                TenantCommandFixture.update(null, null, null, null, null, null, null, null, null, true, null, null);

        UpdateTenantResponse response = tenantService().updateTenant(1L, 10L, request);

        assertThat(response.endDate()).isNull();
        assertThat(tenant.getEndDate()).isNull();
        verify(tenantRepository)
                .findOverlappingTenantIdsExcluding(1L, 10L, LocalDate.of(2026, 6, 1), LocalDate.of(9999, 12, 31));
        verify(roomManager, never()).findOrCreateRoom(any(), any(), any());
    }

    @Test
    @DisplayName("계약 종료일 삭제로 다른 계약과 겹치면 기존 종료일을 유지하고 수정을 거부한다")
    void updateTenantRejectsClearingEndDateWhenOpenEndedContractOverlaps() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(tenantRepository.findOverlappingTenantIdsExcluding(
                        1L, 10L, LocalDate.of(2026, 6, 1), LocalDate.of(9999, 12, 31)))
                .willReturn(List.of(9L));
        UpdateTenantCommand request =
                TenantCommandFixture.update(null, null, null, null, null, null, null, null, null, true, null, null);

        assertThatThrownBy(() -> tenantService().updateTenant(1L, 10L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
        assertThat(tenant.getEndDate()).isEqualTo(LocalDate.of(2027, 5, 31));
        verify(roomManager, never()).findOrCreateRoom(any(), any(), any());
    }

    @Test
    @DisplayName("PATCH로 propertyId를 지정하면 소유권 검증 후 건물을 이동한다")
    void updateTenantMovesToProperty() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(propertyRepository.findActiveByPropertyIdForUpdate(3L)).willReturn(Optional.of(property(3L, 1L)));
        UpdateTenantCommand request =
                TenantCommandFixture.update(null, null, null, null, null, null, null, null, null, false, null, 3L);

        UpdateTenantResponse response = tenantService().updateTenant(1L, 10L, request);

        assertThat(response.propertyId()).isEqualTo(3L);
        assertThat(tenant.getPropertyId()).isEqualTo(3L);
    }

    @Test
    @DisplayName("수정 결과의 시작일이 다른 계약 종료일과 같으면 양끝 포함 중복으로 수정할 수 없다")
    void updateTenantRejectsSameDayInclusiveContractOverlap() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(tenantRepository.findOverlappingTenantIdsExcluding(
                        77L, 10L, LocalDate.of(2026, 3, 15), LocalDate.of(2026, 7, 31)))
                .willReturn(List.of(9L));
        UpdateTenantCommand request = TenantCommandFixture.update(
                null,
                "202",
                null,
                null,
                null,
                null,
                null,
                LocalDate.of(2026, 3, 15),
                LocalDate.of(2026, 7, 31),
                false,
                null,
                null);

        assertThatThrownBy(() -> tenantService().updateTenant(1L, 10L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
    }

    @Test
    @DisplayName("건물을 이동할 때 목적지 건물의 호실 번호 중복을 검사한다")
    void updateTenantChecksRoomNumberAgainstTargetProperty() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        given(propertyRepository.findActiveByPropertyIdForUpdate(3L)).willReturn(Optional.of(property(3L, 1L)));
        given(tenantRepository.findOverlappingTenantIdsExcluding(
                        77L, 10L, LocalDate.of(2026, 6, 1), LocalDate.of(2027, 5, 31)))
                .willReturn(List.of(9L));
        UpdateTenantCommand request =
                TenantCommandFixture.update(null, null, null, null, null, null, null, null, null, false, null, 3L);

        assertThatThrownBy(() -> tenantService().updateTenant(1L, 10L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_ROOM_NUMBER_DUPLICATED);
    }

    @Test
    void approvedPeriodAndRoomChangeSkipsOnlyOverlapValidation() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        LocalDate changedStart = LocalDate.of(2026, 7, 1);
        UpdateTenantCommand approved = new UpdateTenantCommand(
                null,
                "202",
                null,
                null,
                null,
                null,
                null,
                changedStart,
                null,
                false,
                null,
                null,
                null,
                null,
                null,
                null,
                true);

        tenantService().updateTenant(1L, 10L, approved);

        verify(tenantRepository, never()).findOverlappingTenantIdsExcluding(any(), any(), any(), any());
        verify(propertyRepository).findActiveByPropertyIdForUpdate(1L);
        assertThat(tenant.getStartDate()).isEqualTo(changedStart);
        assertThat(tenant.getRoomId()).isEqualTo(77L);
    }

    @Test
    @DisplayName("현재 호실 번호를 그대로 보내면 자기 자신을 중복으로 판단하지 않는다")
    void updateTenantAllowsUnchangedRoomNumber() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        UpdateTenantCommand request =
                TenantCommandFixture.update(null, "101", null, null, null, null, null, null, null, false, null, null);

        UpdateTenantResponse response = tenantService().updateTenant(1L, 10L, request);

        assertThat(response.roomNumber()).isEqualTo("101");
    }

    @Test
    @DisplayName("임차인 수정의 다른 저장 무결성 실패를 그대로 반환한다")
    void updateTenantPreservesIntegrityFailure() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        doThrow(new DataIntegrityViolationException("other_integrity_constraint"))
                .when(tenantRepository)
                .flush();
        UpdateTenantCommand request =
                TenantCommandFixture.update(null, "202", null, null, null, null, null, null, null, false, null, null);

        assertThatThrownBy(() -> tenantService().updateTenant(1L, 10L, request))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessage("other_integrity_constraint");
    }

    @Test
    void updateTenantRejectsEndDateBeforeStartDate() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));
        UpdateTenantCommand request = TenantCommandFixture.update(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                LocalDate.of(2027, 6, 1),
                LocalDate.of(2027, 5, 31),
                false,
                null,
                null);

        assertThatThrownBy(() -> tenantService().updateTenant(1L, 10L, request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_CONTRACT_DATE_INVALID);
    }

    @Test
    void deleteTenantMarksTenantDeletedAndPublishesItsOwner() {
        Tenant tenant = tenant(10L, 1L);
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant));

        tenantService().deleteTenant(1L, 10L);

        assertThat(tenant.isDeleted()).isTrue();
        verify(eventPublisher).publishEvent(new ContractDeletedEvent(10L, 1L));
    }

    @Test
    void forbiddenDeletionDoesNotPublishAnEvent() {
        given(tenantRepository.findActiveByTenantIdForUpdate(10L)).willReturn(Optional.of(tenant(10L, 2L)));

        assertThatThrownBy(() -> tenantService().deleteTenant(1L, 10L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_FORBIDDEN);

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void getTenantThrowsForbiddenForOtherUsersTenant() {
        Tenant tenant = tenant(10L, 2L);
        given(tenantRepository.findByTenantIdAndDeletedAtIsNull(10L)).willReturn(Optional.of(tenant));

        assertThatThrownBy(() -> tenantService().getTenant(1L, 10L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_FORBIDDEN);
    }

    private static CreateTenantCommand defaultCommand(Long propertyId) {
        return command(500000L, null, 0L, 5, LocalDate.of(2026, 6, 1), null, propertyId);
    }

    private static CreateTenantCommand command(
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            int paymentDay,
            LocalDate startDate,
            LocalDate endDate,
            Long propertyId) {
        return command(
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                ExternalBillingTiming.PREPAID,
                ExternalBillingCycle.MONTHLY,
                startDate,
                endDate,
                propertyId);
    }

    private static CreateTenantCommand command(
            Long rentPrice,
            Long maintenanceFee,
            Long depositAmount,
            int paymentDay,
            ExternalBillingTiming billingTiming,
            ExternalBillingCycle rentBillingCycle,
            LocalDate startDate,
            LocalDate endDate,
            Long propertyId) {
        return TenantCommandFixture.create(
                "홍길동",
                "101",
                "010-1234-5678",
                rentPrice,
                maintenanceFee,
                depositAmount,
                paymentDay,
                billingTiming,
                rentBillingCycle,
                startDate,
                endDate,
                // notifyEnabled는 null로 두어 생략 시 기본값(true) 규칙을 계속 검증한다.
                null,
                propertyId);
    }

    private void givenFallbackProperty(Long propertyId) {
        given(propertyRepository.findFirstByUserIdAndDeletedAtIsNullOrderByPropertyIdAsc(1L))
                .willReturn(Optional.of(property(propertyId, 1L)));
        given(propertyRepository.findActiveByPropertyIdForUpdate(propertyId))
                .willReturn(Optional.of(property(propertyId, 1L)));
    }

    private void givenSaveAssignsTenantId(Long tenantId) {
        given(tenantRepository.save(any(Tenant.class))).willAnswer(invocation -> {
            Tenant tenant = invocation.getArgument(0);
            ReflectionTestUtils.setField(tenant, "tenantId", tenantId);
            return tenant;
        });
    }

    private Tenant tenant(Long tenantId, Long userId) {
        return TenantFixture.builder()
                .tenantId(tenantId)
                .userId(userId)
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(500000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 6, 1))
                .endDate(LocalDate.of(2027, 5, 31))
                .build();
    }

    private Property property(Long propertyId, Long userId) {
        return PropertyFixture.builder().propertyId(propertyId).userId(userId).build();
    }
}

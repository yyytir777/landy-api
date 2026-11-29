package com.landy.core.rental.room.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.fixture.PropertyFixture;
import com.landy.core.fixture.RoomFixture;
import com.landy.core.fixture.TenantFixture;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.implementation.RoomManager;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.room.infra.persistence.RoomUpsertRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.room.application.dto.RoomListResponse;
import com.landy.usecases.rental.room.application.dto.RoomResponse;
import com.landy.usecases.rental.room.application.dto.RoomTenantListResponse;
import com.landy.usecases.rental.room.application.dto.UpdateRoomCommand;

@ExtendWith(MockitoExtension.class)
class RoomServiceTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-07-10T03:00:00Z"), ZoneId.of("Asia/Seoul"));

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private RoomUpsertRepository roomUpsertRepository;

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantBillingPolicyRepository tenantBillingPolicyRepository;

    private RoomManager roomManager() {
        return new RoomManager(
                roomRepository,
                roomUpsertRepository,
                propertyRepository,
                tenantRepository,
                tenantBillingPolicyRepository,
                FIXED_CLOCK,
                new com.landy.core.global.infra.persistence.ConstraintViolationClassifier(),
                org.mockito.Mockito.mock(com.landy.core.rental.expense.implementation.RecurringExpenseManager.class));
    }

    @Test
    @DisplayName("호실 목록은 계약 기간 중인 임차인은 현재 세입자로, 없는 호실은 공실로 내려준다")
    void getRoomsDistinguishesOccupiedAndVacantRooms() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(1L)).willReturn(Optional.of(property(1L, 1L)));
        given(roomRepository.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByNameAsc(1L, 1L))
                .willReturn(List.of(room(5L, "101"), room(6L, "102")));
        given(tenantRepository.findAllByUserIdAndRoomIdInAndDeletedAtIsNull(1L, List.of(5L, 6L)))
                .willReturn(List.of(
                        TenantFixture.builder()
                                .tenantId(10L)
                                .roomId(5L)
                                .startDate(LocalDate.of(2026, 6, 1))
                                .build(),
                        TenantFixture.builder()
                                .tenantId(11L)
                                .roomId(6L)
                                .startDate(LocalDate.of(2026, 1, 1))
                                .endDate(LocalDate.of(2026, 6, 30))
                                .build()));

        RoomListResponse response = roomManager().getRooms(1L, 1L);

        assertThat(response.items()).hasSize(2);
        assertThat(response.items().getFirst().currentTenant().tenantId()).isEqualTo(10L);
        assertThat(response.items().getLast().currentTenant()).isNull();
    }

    @Test
    void overlappingCurrentContractsSelectLatestStartThenCreatedAtThenId() {
        given(roomRepository.findByRoomIdAndDeletedAtIsNull(5L)).willReturn(Optional.of(room(5L, "101")));
        LocalDate start = LocalDate.of(2026, 6, 15);
        LocalDateTime created = LocalDateTime.of(2026, 6, 1, 0, 0);
        Tenant olderStart = TenantFixture.builder()
                .tenantId(50L)
                .roomId(5L)
                .startDate(start.minusDays(1))
                .createdAt(created.plusDays(9))
                .build();
        Tenant olderCreated = TenantFixture.builder()
                .tenantId(40L)
                .roomId(5L)
                .startDate(start)
                .createdAt(created.minusDays(1))
                .build();
        Tenant lowerId = TenantFixture.builder()
                .tenantId(20L)
                .roomId(5L)
                .startDate(start)
                .createdAt(created)
                .build();
        Tenant representative = TenantFixture.builder()
                .tenantId(30L)
                .roomId(5L)
                .startDate(start)
                .createdAt(created)
                .build();
        List<Tenant> contracts = List.of(olderStart, olderCreated, lowerId, representative);
        given(tenantRepository.findAllByUserIdAndRoomIdInAndDeletedAtIsNull(1L, List.of(5L)))
                .willReturn(contracts, contracts.reversed());
        assertThat(roomManager().getRoom(1L, 5L).currentTenant().tenantId()).isEqualTo(30L);
        assertThat(roomManager().getRoom(1L, 5L).currentTenant().tenantId()).isEqualTo(30L);
    }

    @Test
    @DisplayName("호실 임차인 시간축은 CURRENT, FUTURE, PAST 순으로 계약 내용과 기준일을 반환한다")
    void getRoomTenantsClassifiesAndOrdersTenantTimeline() {
        given(roomRepository.findByRoomIdAndDeletedAtIsNull(5L)).willReturn(Optional.of(room(5L, "101")));
        var pastOlder = TenantFixture.builder()
                .tenantId(11L)
                .roomId(5L)
                .startDate(LocalDate.of(2024, 1, 1))
                .endDate(LocalDate.of(2024, 12, 31))
                .build();
        var futureLater = TenantFixture.builder()
                .tenantId(14L)
                .roomId(5L)
                .startDate(LocalDate.of(2027, 6, 1))
                .build();
        var current = TenantFixture.builder()
                .tenantId(12L)
                .roomId(5L)
                .name("현재 세입자")
                .maintenanceFee(50_000L)
                .depositAmount(10_000_000L)
                .startDate(LocalDate.of(2026, 1, 1))
                .endDate(LocalDate.of(2026, 12, 31))
                .build();
        var futureSooner = TenantFixture.builder()
                .tenantId(13L)
                .roomId(5L)
                .startDate(LocalDate.of(2027, 1, 1))
                .build();
        var pastNewer = TenantFixture.builder()
                .tenantId(15L)
                .roomId(5L)
                .startDate(LocalDate.of(2025, 1, 1))
                .endDate(LocalDate.of(2025, 12, 31))
                .build();
        given(tenantRepository.findAllByUserIdAndRoomIdAndDeletedAtIsNullOrderByStartDateDescTenantIdDesc(1L, 5L))
                .willReturn(List.of(futureLater, pastOlder, current, futureSooner, pastNewer));
        given(tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(List.of(14L, 11L, 12L, 13L, 15L)))
                .willReturn(List.of(
                        TenantBillingPolicy.builder()
                                .tenantId(12L)
                                .effectiveFromMonth(LocalDate.of(2026, 1, 1))
                                .rentPrice(500_000L)
                                .maintenanceFee(50_000L)
                                .paymentDay(5)
                                .build(),
                        TenantBillingPolicy.builder()
                                .tenantId(12L)
                                .effectiveFromMonth(LocalDate.of(2026, 7, 1))
                                .rentPrice(550_000L)
                                .maintenanceFee(50_000L)
                                .paymentDay(5)
                                .build()));

        RoomTenantListResponse response = roomManager().getRoomTenants(1L, 5L, LocalDate.of(2026, 7, 10));

        assertThat(response.asOfDate()).isEqualTo(LocalDate.of(2026, 7, 10));
        assertThat(response.items()).extracting(item -> item.tenantId()).containsExactly(12L, 13L, 14L, 15L, 11L);
        assertThat(response.items())
                .extracting(item -> item.contractStatus().name())
                .containsExactly("CURRENT", "FUTURE", "FUTURE", "PAST", "PAST");
        assertThat(response.items().getFirst().roomNumber()).isEqualTo("101");
        assertThat(response.items().getFirst().maintenanceFee()).isEqualTo(50_000L);
        assertThat(response.items().getFirst().depositAmount()).isEqualTo(10_000_000L);
        assertThat(response.items().getFirst().billingPolicyEffectiveFromMonth())
                .isEqualTo("2026-07");
        assertThat(response.items().get(1).billingPolicyEffectiveFromMonth()).isEqualTo("2027-01");
    }

    @Test
    @DisplayName("asOfDate를 생략하면 서버 오늘을 계약 기준일로 사용한다")
    void getRoomTenantsUsesServerDateByDefault() {
        given(roomRepository.findByRoomIdAndDeletedAtIsNull(5L)).willReturn(Optional.of(room(5L, "101")));
        given(tenantRepository.findAllByUserIdAndRoomIdAndDeletedAtIsNullOrderByStartDateDescTenantIdDesc(1L, 5L))
                .willReturn(List.of());

        RoomTenantListResponse response = roomManager().getRoomTenants(1L, 5L, null);

        assertThat(response.asOfDate()).isEqualTo(LocalDate.of(2026, 7, 10));
        verify(tenantBillingPolicyRepository, never()).findAllByTenantIdInAndDeletedAtIsNull(any());
    }

    @Test
    @DisplayName("타인 소유 건물의 호실 목록은 조회할 수 없다")
    void getRoomsRejectsOtherUsersProperty() {
        given(propertyRepository.findByPropertyIdAndDeletedAtIsNull(2L)).willReturn(Optional.of(property(2L, 999L)));

        assertThatThrownBy(() -> roomManager().getRooms(1L, 2L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_FORBIDDEN);
    }

    @Test
    @DisplayName("이름이 그대로면 현재 상태를 반환한다")
    void updateRoomReturnsCurrentStateWhenNameUnchanged() {
        given(roomRepository.findByRoomIdAndDeletedAtIsNull(5L)).willReturn(Optional.of(room(5L, "101")));
        given(tenantRepository.findAllByUserIdAndRoomIdInAndDeletedAtIsNull(1L, List.of(5L)))
                .willReturn(List.of());

        RoomResponse response = roomManager().updateRoom(1L, 5L, new UpdateRoomCommand("101"));

        assertThat(response.name()).isEqualTo("101");
    }

    @Test
    @DisplayName("다른 활성 호실이 쓰는 이름으로는 바꿀 수 없다")
    void updateRoomRejectsDuplicatedName() {
        Room room = room(5L, "101");
        given(roomRepository.findByRoomIdAndDeletedAtIsNull(5L)).willReturn(Optional.of(room));
        given(roomRepository.existsByPropertyIdAndNameAndDeletedAtIsNull(room.getPropertyId(), "102"))
                .willReturn(true);

        assertThatThrownBy(() -> roomManager().updateRoom(1L, 5L, new UpdateRoomCommand("102")))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ROOM_NAME_DUPLICATED);
    }

    @Test
    @DisplayName("타인 소유 호실에는 접근할 수 없다")
    void updateRoomRejectsOtherUsersRoom() {
        given(roomRepository.findByRoomIdAndDeletedAtIsNull(5L))
                .willReturn(Optional.of(
                        RoomFixture.builder().roomId(5L).userId(999L).build()));

        assertThatThrownBy(() -> roomManager().updateRoom(1L, 5L, new UpdateRoomCommand("102")))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ROOM_FORBIDDEN);
    }

    @Test
    @DisplayName("같은 이름의 활성 호실이 있으면 재사용하고 없으면 생성한다")
    void findOrCreateRoomReusesExistingActiveRoom() {
        Room existing = room(5L, "101");
        given(roomRepository.findByPropertyIdAndNameAndDeletedAtIsNull(1L, "101"))
                .willReturn(Optional.of(existing));

        Room resolved = roomManager().findOrCreateRoom(1L, 1L, "101");

        assertThat(resolved).isSameAs(existing);
        verify(roomUpsertRepository, never()).insertActiveIfAbsent(any(), any(), any());
    }

    @Test
    @DisplayName("활성 호실이 없으면 새로 생성한다")
    void findOrCreateRoomCreatesRoomWhenAbsent() {
        Room created = room(7L, "301");
        given(roomRepository.findByPropertyIdAndNameAndDeletedAtIsNull(1L, "301"))
                .willReturn(Optional.empty(), Optional.of(created));

        Room resolved = roomManager().findOrCreateRoom(1L, 1L, "301");

        assertThat(resolved).isSameAs(created);
        verify(roomUpsertRepository).insertActiveIfAbsent(1L, 1L, "301");
    }

    @Test
    @DisplayName("upsert 후에도 활성 호실이 없으면 내부 오류가 발생한다")
    void findOrCreateRoomThrowsInternalErrorWhenUpsertedRoomCannotBeFound() {
        given(roomRepository.findByPropertyIdAndNameAndDeletedAtIsNull(1L, "301"))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> roomManager().findOrCreateRoom(1L, 1L, "301"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.INTERNAL_ERROR);
        verify(roomUpsertRepository).insertActiveIfAbsent(1L, 1L, "301");
    }

    private Room room(Long roomId, String name) {
        return RoomFixture.builder()
                .roomId(roomId)
                .userId(1L)
                .propertyId(1L)
                .name(name)
                .build();
    }

    private Property property(Long propertyId, Long userId) {
        return PropertyFixture.builder().propertyId(propertyId).userId(userId).build();
    }
}

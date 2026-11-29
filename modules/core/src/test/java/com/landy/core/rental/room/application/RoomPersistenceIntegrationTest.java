package com.landy.core.rental.room.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willReturn;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.CoreIntegrationTestApplication;
import com.landy.core.fixture.TenantCommandFixture;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.room.application.RoomUseCase;
import com.landy.usecases.rental.room.application.dto.CreateRoomCommand;
import com.landy.usecases.rental.room.application.dto.RoomListResponse;
import com.landy.usecases.rental.room.application.dto.RoomResponse;
import com.landy.usecases.rental.room.application.dto.RoomTenantListResponse;
import com.landy.usecases.rental.room.application.dto.UpdateRoomCommand;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.dto.TenantResponse;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantContractStatus;

/** 실제 호실·임차인 작업으로 공실 연결과 표시 동기화, 계약 삭제 이후 호실의 수명을 검증한다. */
@ActiveProfiles({"test", "core-integration-test"})
@SpringBootTest(
        classes = CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml")
@Transactional
class RoomPersistenceIntegrationTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private RoomUseCase roomUseCase;

    @Autowired
    private TenantUseCase tenantUseCase;

    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private Clock clock;

    private Long ownerId;
    private Long propertyId;

    @BeforeEach
    void setUp() {
        willReturn(Instant.parse("2026-07-10T03:00:00Z")).given(clock).instant();
        willReturn(SEOUL).given(clock).getZone();
        User owner = userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        ownerId = owner.getUserId();
        Property property = propertyRepository.save(
                Property.builder().userId(ownerId).name("서초 빌라").build());
        propertyId = property.getPropertyId();
    }

    @Test
    void createVacantRoomAppearsInListWithoutCurrentTenant() {
        Long roomId = createRoom("301");
        flushAndClear();

        RoomListResponse rooms = roomUseCase.getRooms(ownerId, propertyId);
        assertThat(rooms.items()).singleElement().satisfies(room -> {
            assertThat(room.roomId()).isEqualTo(roomId);
            assertThat(room.name()).isEqualTo("301");
            assertThat(room.currentTenant()).isNull();
        });
        assertThat(roomRepository.findById(roomId).orElseThrow().isDeleted()).isFalse();
    }

    @Test
    void createRoomRejectsDuplicatedName() {
        Long roomId = createRoom("301");

        assertThatThrownBy(() -> createRoom("301"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ROOM_NAME_DUPLICATED);
        RoomListResponse rooms = roomUseCase.getRooms(ownerId, propertyId);
        assertThat(rooms.items())
                .singleElement()
                .satisfies(room -> assertThat(room.roomId()).isEqualTo(roomId));
    }

    @Test
    void legacyTenantCreationJoinsExistingVacantRoom() {
        Long roomId = createRoom("301");
        Long tenantId = createTenantInRoom("301");
        flushAndClear();

        RoomListResponse rooms = roomUseCase.getRooms(ownerId, propertyId);
        assertThat(rooms.items()).singleElement().satisfies(room -> {
            assertThat(room.roomId()).isEqualTo(roomId);
            assertThat(room.currentTenant()).isNotNull();
            assertThat(room.currentTenant().tenantId()).isEqualTo(tenantId);
            assertThat(room.currentTenant().name()).isEqualTo("홍길동");
        });
        TenantResponse tenant = tenantUseCase.getTenant(ownerId, tenantId);
        assertThat(tenant.roomId()).isEqualTo(roomId);
        assertThat(tenantRepository.findById(tenantId).orElseThrow().getRoomId())
                .isEqualTo(roomId);
    }

    @Test
    void getRoomAndTenantTimelineByRoomId() {
        Long roomId = createRoom("301");
        Long tenantId = createTenantInRoom("301");
        flushAndClear();

        RoomResponse room = roomUseCase.getRoom(ownerId, roomId);
        assertThat(room.roomId()).isEqualTo(roomId);
        assertThat(room.propertyId()).isEqualTo(propertyId);
        assertThat(room.name()).isEqualTo("301");
        assertThat(room.currentTenant().tenantId()).isEqualTo(tenantId);

        LocalDate asOfDate = LocalDate.of(2026, 7, 10);
        RoomTenantListResponse timeline = roomUseCase.getRoomTenants(ownerId, roomId, asOfDate);
        assertThat(timeline.asOfDate()).isEqualTo(asOfDate);
        assertThat(timeline.items()).singleElement().satisfies(tenant -> {
            assertThat(tenant.tenantId()).isEqualTo(tenantId);
            assertThat(tenant.propertyId()).isEqualTo(propertyId);
            assertThat(tenant.roomId()).isEqualTo(roomId);
            assertThat(tenant.roomNumber()).isEqualTo("301");
            assertThat(tenant.contractStatus()).isEqualTo(ExternalTenantContractStatus.CURRENT);
            assertThat(tenant.billingPolicyEffectiveFromMonth()).isEqualTo("2026-06");
        });
    }

    @Test
    void renamingRoomSyncsTenantRoomNumber() {
        Long roomId = createRoom("301");
        Long tenantId = createTenantInRoom("301");

        RoomResponse renamed = roomUseCase.updateRoom(ownerId, roomId, new UpdateRoomCommand("301호"));
        assertThat(renamed.name()).isEqualTo("301호");
        assertThat(renamed.currentTenant().tenantId()).isEqualTo(tenantId);
        flushAndClear();

        TenantResponse tenant = tenantUseCase.getTenant(ownerId, tenantId);
        assertThat(tenant.roomNumber()).isEqualTo("301호");
        assertThat(tenant.roomId()).isEqualTo(roomId);
        assertThat(roomRepository.findById(roomId).orElseThrow().getName()).isEqualTo("301호");
    }

    @Test
    void deletingTenantLeavesVacantRoomAndVacantRoomIsDeletable() {
        Long roomId = createRoom("301");
        Long tenantId = createTenantInRoom("301");
        assertThatThrownBy(() -> roomUseCase.deleteRoom(ownerId, roomId))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ROOM_HAS_TENANTS);

        tenantUseCase.deleteTenant(ownerId, tenantId);
        flushAndClear();
        RoomListResponse vacantRooms = roomUseCase.getRooms(ownerId, propertyId);
        assertThat(vacantRooms.items()).singleElement().satisfies(room -> {
            assertThat(room.roomId()).isEqualTo(roomId);
            assertThat(room.currentTenant()).isNull();
        });
        assertThat(tenantRepository.findById(tenantId).orElseThrow().isDeleted())
                .isTrue();
        assertThat(roomRepository.findById(roomId).orElseThrow().isDeleted()).isFalse();

        roomUseCase.deleteRoom(ownerId, roomId);
        flushAndClear();
        RoomListResponse remainingRooms = roomUseCase.getRooms(ownerId, propertyId);
        assertThat(remainingRooms.items()).isEmpty();
        assertThat(roomRepository.findById(roomId).orElseThrow().isDeleted()).isTrue();
    }

    private Long createRoom(String name) {
        return roomUseCase.createRoom(ownerId, propertyId, new CreateRoomCommand(name));
    }

    private Long createTenantInRoom(String roomNumber) {
        CreateTenantCommand command = TenantCommandFixture.create(
                "홍길동",
                roomNumber,
                "010-1234-5678",
                500000L,
                null,
                10000000L,
                5,
                ExternalBillingTiming.PREPAID,
                ExternalBillingCycle.MONTHLY,
                LocalDate.of(2026, 6, 1),
                null,
                null,
                propertyId);
        return tenantUseCase.createTenant(ownerId, command);
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }
}

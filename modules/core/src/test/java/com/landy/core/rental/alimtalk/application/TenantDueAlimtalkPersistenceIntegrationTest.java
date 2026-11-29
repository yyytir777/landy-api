package com.landy.core.rental.alimtalk.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willReturn;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.CoreIntegrationTestApplication;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.alimtalk.application.TenantAlimtalkUseCase;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkBulkResponse;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkCommand;
import com.landy.usecases.rental.alimtalk.application.dto.TenantDueAlimtalkResponse;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.CreateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingCycle;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;
import com.landy.usecases.rental.tenant.application.type.ExternalContractType;

@org.springframework.test.context.ActiveProfiles({"test", "core-integration-test"})
@SpringBootTest(
        classes = CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml")
@Transactional
class TenantDueAlimtalkPersistenceIntegrationTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @MockitoBean
    private Clock clock;

    @Autowired
    private TenantAlimtalkUseCase tenantAlimtalkUseCase;

    @Autowired
    private TenantUseCase tenantUseCase;

    private Long ownerId;
    private Long otherOwnerId;
    private Long propertyId;
    private Long tenantId;
    private Long otherOwnerTenantId;

    @BeforeEach
    void setUp() {
        willReturn(Instant.parse("2026-09-18T03:00:00Z")).given(clock).instant();
        willReturn(SEOUL).given(clock).getZone();

        User owner = saveUser();
        ownerId = owner.getUserId();
        Property property = propertyRepository.save(
                Property.builder().userId(owner.getUserId()).name("서초 빌라").build());
        propertyId = property.getPropertyId();
        tenantId = saveTenant(owner, propertyId, "101", "홍길동", 1_000_000L).getTenantId();
        saveTenant(owner, propertyId, "102", "김임대", 500_000L);

        User otherOwner = saveUser();
        otherOwnerId = otherOwner.getUserId();
        Property otherProperty = propertyRepository.save(
                Property.builder().userId(otherOwner.getUserId()).name("남의 빌라").build());
        otherOwnerTenantId = saveTenant(otherOwner, otherProperty.getPropertyId(), "201", "박세입", 700_000L)
                .getTenantId();
    }

    @Test
    void defaultsToDisabledAndTogglesPerTenant() {
        assertThat(tenantUseCase.getTenant(ownerId, tenantId).dueAlimtalkEnabled())
                .isFalse();
        TenantDueAlimtalkResponse response =
                tenantAlimtalkUseCase.updateDueAlimtalk(ownerId, tenantId, new TenantDueAlimtalkCommand(true));
        assertThat(response.tenantId()).isEqualTo(tenantId);
        assertThat(response.dueAlimtalkEnabled()).isTrue();
        assertThat(tenantRepository.findById(tenantId).orElseThrow().isDueAlimtalkEnabled())
                .isTrue();
    }

    @Test
    void bulkToggleCountsOnlyChangedTenants() {
        tenantAlimtalkUseCase.updateDueAlimtalk(ownerId, tenantId, new TenantDueAlimtalkCommand(true));
        TenantDueAlimtalkBulkResponse response =
                tenantAlimtalkUseCase.updateAllDueAlimtalk(ownerId, new TenantDueAlimtalkCommand(true));
        assertThat(response.dueAlimtalkEnabled()).isTrue();
        assertThat(response.updatedCount()).isEqualTo(1);
        assertThat(tenantUseCase.getTenants(ownerId, null).items()).allMatch(t -> t.dueAlimtalkEnabled());
        assertThat(tenantAlimtalkUseCase
                        .updateAllDueAlimtalk(ownerId, new TenantDueAlimtalkCommand(false))
                        .updatedCount())
                .isEqualTo(2);
    }

    @Test
    void bulkToggleDoesNotTouchOtherOwners() {
        assertThat(tenantAlimtalkUseCase
                        .updateAllDueAlimtalk(ownerId, new TenantDueAlimtalkCommand(true))
                        .updatedCount())
                .isEqualTo(2);
        assertThat(tenantRepository.findById(otherOwnerTenantId).orElseThrow().isDueAlimtalkEnabled())
                .isFalse();
        assertThat(tenantAlimtalkUseCase
                        .updateAllDueAlimtalk(otherOwnerId, new TenantDueAlimtalkCommand(true))
                        .updatedCount())
                .isEqualTo(1);
    }

    @Test
    void forbidsOtherOwnersTenant() {
        assertThatThrownBy(() -> tenantAlimtalkUseCase.updateDueAlimtalk(
                        ownerId, otherOwnerTenantId, new TenantDueAlimtalkCommand(true)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_FORBIDDEN);
    }

    @Test
    void enablesOnCreate() {
        roomRepository.save(Room.builder()
                .userId(ownerId)
                .propertyId(propertyId)
                .name("301")
                .build());
        Long created = tenantUseCase.createTenant(
                ownerId,
                new CreateTenantCommand(
                        "신규세입",
                        "301",
                        "010-2222-3333",
                        800000L,
                        0L,
                        10000000L,
                        10,
                        ExternalBillingTiming.PREPAID,
                        ExternalBillingCycle.MONTHLY,
                        LocalDate.of(2026, 9, 1),
                        null,
                        null,
                        propertyId,
                        ExternalContractType.ROOM,
                        null,
                        null,
                        true));
        assertThat(tenantRepository.findById(created).orElseThrow().isDueAlimtalkEnabled())
                .isTrue();
        assertThat(tenantRepository.findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(ownerId))
                .filteredOn(tenant -> "신규세입".equals(tenant.getName()))
                .singleElement()
                .matches(Tenant::isDueAlimtalkEnabled);
    }

    private User saveUser() {
        return userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
    }

    private Tenant saveTenant(User owner, Long propertyId, String roomName, String name, long rentPrice) {
        Room room = roomRepository.save(Room.builder()
                .userId(owner.getUserId())
                .propertyId(propertyId)
                .name(roomName)
                .build());
        return tenantRepository.save(Tenant.builder()
                .userId(owner.getUserId())
                .propertyId(propertyId)
                .roomId(room.getRoomId())
                .name(name)
                .phone("010-1234-5678")
                .rentPrice(rentPrice)
                .depositAmount(10_000_000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 6, 1))
                .build());
    }
}

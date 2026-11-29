package com.landy.core.rental.room.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willReturn;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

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
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.domain.entity.RoomMemo;
import com.landy.core.rental.room.infra.persistence.RoomMemoRepository;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.type.BillingTiming;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.room.application.RoomMemoUseCase;
import com.landy.usecases.rental.room.application.dto.CreateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.RoomMemoListResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoPinResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoTenantSnapshotResponse;
import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoPinCommand;
import com.landy.usecases.rental.tenant.application.TenantUseCase;
import com.landy.usecases.rental.tenant.application.dto.UpdateTenantCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalBillingTiming;

/** 작성 시점 스냅샷과 고정·페이징·삭제의 실제 저장 동작을 HTTP 없이 검증한다. */
@SpringBootTest(
        classes = CoreIntegrationTestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.config.import=classpath:landy-runtime.yml,classpath:landy-test.yml")
@ActiveProfiles({"test", "core-integration-test"})
@Transactional
class RoomMemoPersistenceIntegrationTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private RoomMemoRepository roomMemoRepository;

    @Autowired
    private RoomMemoUseCase roomMemoUseCase;

    @Autowired
    private TenantUseCase tenantUseCase;

    @MockitoBean
    private Clock clock;

    private Long userId;
    private Long propertyId;
    private Long roomId;
    private Long tenantId;

    @BeforeEach
    void setUp() {
        willReturn(ZoneId.of("Asia/Seoul")).given(clock).getZone();
        at("2026-07-10T03:00:00Z");
        User user = userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .provider(OAuthProvider.GOOGLE)
                .userStatus(UserStatus.VERIFIED)
                .build());
        userId = user.getUserId();
        Property property = propertyRepository.save(Property.create(userId, "서초 빌라", null));
        propertyId = property.getPropertyId();
        Room room = roomRepository.save(
                Room.builder().userId(userId).propertyId(propertyId).name("101").build());
        roomId = room.getRoomId();
        Tenant tenant = tenantRepository.save(Tenant.builder()
                .userId(userId)
                .propertyId(propertyId)
                .roomId(roomId)
                .name("홍길동")
                .phone("010-1234-5678")
                .rentPrice(500000L)
                .maintenanceFee(50000L)
                .depositAmount(10000000L)
                .paymentDay(5)
                .billingTiming(BillingTiming.POSTPAID)
                .startDate(LocalDate.of(2026, 6, 1))
                .endDate(LocalDate.of(2027, 5, 31))
                .build());
        tenantId = tenant.getTenantId();
    }

    @Test
    void memoSnapshotIsFrozenAtWriteTimeAndContentUpdate() {
        Long memoId = roomMemoUseCase.createMemo(userId, roomId, new CreateRoomMemoCommand("벽지 곰팡이 발견", tenantId));
        UpdateTenantCommand tenantCommand = TenantCommandFixture.update(
                "김철수", null, null, 990000L, null, null, null, null, null, false, null, null);
        tenantUseCase.updateTenant(userId, tenantId, tenantCommand);
        RoomMemoResponse updated =
                roomMemoUseCase.updateMemo(userId, roomId, memoId, new UpdateRoomMemoCommand("보수 완료"));
        RoomMemoTenantSnapshotResponse snapshot = updated.tenantSnapshot();
        assertThat(updated.content()).isEqualTo("보수 완료");
        assertThat(updated.pinnedAt()).isNull();
        assertThat(snapshot.tenantId()).isEqualTo(tenantId);
        assertThat(snapshot.name()).isEqualTo("홍길동");
        assertThat(snapshot.phone()).isEqualTo("010-1234-5678");
        assertThat(snapshot.rentPrice()).isEqualTo(500000L);
        assertThat(snapshot.maintenanceFee()).isEqualTo(50000L);
        assertThat(snapshot.depositAmount()).isEqualTo(10000000L);
        assertThat(snapshot.paymentDay()).isEqualTo(5);
        assertThat(snapshot.billingTiming()).isEqualTo(ExternalBillingTiming.POSTPAID);
        assertThat(snapshot.startDate()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(snapshot.endDate()).isEqualTo(LocalDate.of(2027, 5, 31));
        RoomMemoListResponse response = list(0, 10);
        assertThat(response.items()).singleElement().satisfies(memo -> {
            assertThat(memo.roomMemoId()).isEqualTo(memoId);
            assertThat(memo.content()).isEqualTo("보수 완료");
            assertThat(memo.tenantSnapshot()).isEqualTo(snapshot);
        });
        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(10);
        assertThat(response.hasNext()).isFalse();
    }

    @Test
    void memoWithoutTenantHasNoSnapshot() {
        create("보일러 점검 예정");
        RoomMemoResponse memo = list(0, 10).items().getFirst();
        assertThat(memo.content()).isEqualTo("보일러 점검 예정");
        assertThat(memo.tenantSnapshot()).isNull();
    }

    @Test
    void pinOrderIsIdempotentAndRepinningRecordsNewTime() {
        Long first = create("첫 번째 메모");
        Long second = create("두 번째 메모");
        at("2026-07-10T03:01:00Z");
        RoomMemoPinResponse firstPin = pin(first, true);
        at("2026-07-10T03:02:00Z");
        RoomMemoPinResponse secondPin = pin(second, true);
        assertThat(firstPin.pinnedAt()).isEqualTo(LocalDateTime.of(2026, 7, 10, 12, 1));
        assertThat(secondPin.pinnedAt()).isEqualTo(LocalDateTime.of(2026, 7, 10, 12, 2));
        assertThat(list(0, 10).items()).extracting(RoomMemoResponse::roomMemoId).containsExactly(second, first);
        at("2026-07-10T03:03:00Z");
        assertThat(pin(first, true).pinnedAt()).isEqualTo(firstPin.pinnedAt());
        assertThat(list(0, 10).items()).extracting(RoomMemoResponse::roomMemoId).containsExactly(second, first);
        assertThat(pin(second, false).pinnedAt()).isNull();
        assertThat(list(0, 10).items()).extracting(RoomMemoResponse::roomMemoId).containsExactly(first, second);
        at("2026-07-10T03:04:00Z");
        assertThat(pin(second, true).pinnedAt()).isEqualTo(LocalDateTime.of(2026, 7, 10, 12, 4));
        assertThat(list(0, 10).items()).extracting(RoomMemoResponse::roomMemoId).containsExactly(second, first);
    }

    @Test
    void paginationSpansPinnedAndUnpinnedGroups() {
        Long olderUnpinned = create("일반 메모 1");
        Long newerUnpinned = create("일반 메모 2");
        Long olderPinned = create("고정 메모 1");
        Long newerPinned = create("고정 메모 2");
        at("2026-07-10T03:01:00Z");
        pin(olderPinned, true);
        at("2026-07-10T03:02:00Z");
        pin(newerPinned, true);
        RoomMemoListResponse first = list(0, 2);
        RoomMemoListResponse second = list(1, 2);
        assertThat(first.items()).extracting(RoomMemoResponse::roomMemoId).containsExactly(newerPinned, olderPinned);
        assertThat(first.page()).isEqualTo(1);
        assertThat(first.hasNext()).isTrue();
        assertThat(second.items())
                .extracting(RoomMemoResponse::roomMemoId)
                .containsExactly(newerUnpinned, olderUnpinned);
        assertThat(second.page()).isEqualTo(2);
        assertThat(second.hasNext()).isFalse();
    }

    @Test
    void freshFirstPageReflectsChangedPinOrdering() {
        Long older = create("이전 메모");
        Long newer = create("최근 메모");
        assertThat(list(0, 1).items()).extracting(RoomMemoResponse::roomMemoId).containsExactly(newer);
        assertThat(list(0, 1).hasNext()).isTrue();
        at("2026-07-10T03:01:00Z");
        pin(older, true);
        assertThat(list(0, 1).items()).extracting(RoomMemoResponse::roomMemoId).containsExactly(older);
    }

    @Test
    void pageSizeIsClampedAndDeletedPinnedMemoIsExcluded() {
        Long memoId = create("메모");
        pin(memoId, true);
        roomMemoUseCase.deleteMemo(userId, roomId, memoId);
        assertThat(roomMemoRepository.findById(memoId).orElseThrow().getDeletedAt())
                .isNotNull();
        RoomMemoListResponse response = list(1, 1000);
        assertThat(response.items()).isEmpty();
        assertThat(response.page()).isEqualTo(2);
        assertThat(response.size()).isEqualTo(100);
        assertThat(response.hasNext()).isFalse();
        assertThat(list(0, 10).items()).isEmpty();
    }

    @Test
    void memoAttachmentRequiresAnExistingTenantOfTheSameOwnerAndRoom() {
        Room other = roomRepository.save(
                Room.builder().userId(userId).propertyId(propertyId).name("102").build());
        assertThatThrownBy(() -> roomMemoUseCase.createMemo(
                        userId, other.getRoomId(), new CreateRoomMemoCommand("메모", tenantId)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.ROOM_TENANT_MISMATCH);

        tenantRepository.findById(tenantId).orElseThrow().markDeleted(LocalDateTime.now(clock));
        assertThatThrownBy(() -> roomMemoUseCase.createMemo(userId, roomId, new CreateRoomMemoCommand("메모", tenantId)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_NOT_FOUND);

        Tenant foreignTenant = tenantRepository.save(Tenant.builder()
                .userId(userId + 1)
                .propertyId(propertyId)
                .roomId(roomId)
                .name("타인 임차인")
                .phone("010-9999-9999")
                .rentPrice(500000L)
                .paymentDay(5)
                .startDate(LocalDate.of(2026, 6, 1))
                .build());
        assertThatThrownBy(() -> roomMemoUseCase.createMemo(
                        userId, roomId, new CreateRoomMemoCommand("메모", foreignTenant.getTenantId())))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.TENANT_FORBIDDEN);
        assertThat(list(0, 10).items()).isEmpty();
    }

    @Test
    void memoWritesRejectOtherOwnersAndRoomsWithoutChangingTheirData() {
        Room otherRoom = roomRepository.save(
                Room.builder().userId(userId).propertyId(propertyId).name("102").build());
        Long ownMemoId = create("원래 메모");
        RoomMemo foreignMemo = roomMemoRepository.save(RoomMemo.builder()
                .userId(userId + 1)
                .roomId(roomId)
                .content("타인 메모")
                .build());

        for (Long targetRoomId : new Long[] {roomId, otherRoom.getRoomId()}) {
            Long targetMemoId = targetRoomId.equals(roomId) ? foreignMemo.getRoomMemoId() : ownMemoId;
            assertThatThrownBy(() -> roomMemoUseCase.updateMemo(
                            userId, targetRoomId, targetMemoId, new UpdateRoomMemoCommand("변경 메모")))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.ROOM_MEMO_NOT_FOUND);
            assertThatThrownBy(() -> roomMemoUseCase.updateMemoPin(
                            userId, targetRoomId, targetMemoId, new UpdateRoomMemoPinCommand(true)))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.ROOM_MEMO_NOT_FOUND);
            assertThatThrownBy(() -> roomMemoUseCase.deleteMemo(userId, targetRoomId, targetMemoId))
                    .isInstanceOf(BusinessException.class)
                    .extracting("errorCode")
                    .isEqualTo(ErrorCode.ROOM_MEMO_NOT_FOUND);
        }
        assertThat(roomMemoRepository.findById(ownMemoId).orElseThrow()).satisfies(memo -> {
            assertThat(memo.getContent()).isEqualTo("원래 메모");
            assertThat(memo.getPinnedAt()).isNull();
            assertThat(memo.isDeleted()).isFalse();
        });
        assertThat(foreignMemo.getContent()).isEqualTo("타인 메모");
        assertThat(foreignMemo.getPinnedAt()).isNull();
        assertThat(foreignMemo.isDeleted()).isFalse();
    }

    private Long create(String content) {
        return roomMemoUseCase.createMemo(userId, roomId, new CreateRoomMemoCommand(content, null));
    }

    private RoomMemoListResponse list(int page, int size) {
        return roomMemoUseCase.getMemos(userId, roomId, new PageQuery(page, size));
    }

    private RoomMemoPinResponse pin(Long memoId, boolean pinned) {
        return roomMemoUseCase.updateMemoPin(userId, roomId, memoId, new UpdateRoomMemoPinCommand(pinned));
    }

    private void at(String instant) {
        willReturn(Instant.parse(instant)).given(clock).instant();
    }
}

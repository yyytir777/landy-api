package com.landy.core.rental.room.implementation;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.infra.persistence.ConstraintViolationClassifier;
import com.landy.core.rental.expense.implementation.RecurringExpenseManager;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.domain.entity.Room;
import com.landy.core.rental.room.infra.persistence.RoomRepository;
import com.landy.core.rental.room.infra.persistence.RoomUpsertRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.domain.entity.TenantBillingPolicy;
import com.landy.core.rental.tenant.infra.persistence.TenantBillingPolicyRepository;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.room.application.dto.CreateRoomCommand;
import com.landy.usecases.rental.room.application.dto.RoomListResponse;
import com.landy.usecases.rental.room.application.dto.RoomResponse;
import com.landy.usecases.rental.room.application.dto.RoomTenantListResponse;
import com.landy.usecases.rental.room.application.dto.RoomTenantResponse;
import com.landy.usecases.rental.room.application.dto.UpdateRoomCommand;
import com.landy.usecases.rental.tenant.application.type.ExternalTenantContractStatus;

/**
 * 호실(공실 포함)의 조회·생성·수정·삭제, 현재 임차인과 전체 계약 시간축 조회,
 * 임차인 경로가 공유하는 호실 해석(find-or-create)을 소유한다.
 *
 * <p>불변식: 미삭제 임차인이 참조하는 호실은 삭제할 수 없으므로(deleteRoom 가드, 건물 삭제·탈퇴 캐스케이드의
 * 선행 조건 모두 이 규칙을 지킨다) <b>미삭제 임차인 ⇒ 미삭제 호실</b>이 항상 성립한다.
 */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class RoomManager {

    private static final String ROOM_NAME_UNIQUE_INDEX = "ux_rooms_property_name_active";

    private final RoomRepository roomRepository;
    private final RoomUpsertRepository roomUpsertRepository;
    private final PropertyRepository propertyRepository;
    private final TenantRepository tenantRepository;
    private final TenantBillingPolicyRepository tenantBillingPolicyRepository;
    private final Clock clock;
    private final ConstraintViolationClassifier constraintViolationClassifier;
    private final RecurringExpenseManager recurringExpenseManager;

    /**
     * 경로로 지정한 단일 건물의 활성 호실을 이름순으로 조회한다(사용자의 전체 건물 호실 collection이 아니다).
     * 조회 시점 기준 재실(계약 기간 중) 임차인을 currentTenant로 함께 내려 공실을 구분한다.
     * 기간 중복을 승인한 계약이 여러 개면 가장 최근 시작한 계약을 대표로 표시한다.
     */
    public RoomListResponse getRooms(Long userId, Long propertyId) {
        validatePropertyOwnership(userId, propertyId);
        List<Room> rooms =
                roomRepository.findAllByUserIdAndPropertyIdAndDeletedAtIsNullOrderByNameAsc(userId, propertyId);
        if (rooms.isEmpty()) {
            return new RoomListResponse(List.of());
        }

        List<Long> roomIds = rooms.stream().map(Room::getRoomId).toList();
        Map<Long, Tenant> currentTenants = findCurrentTenants(userId, roomIds);
        List<RoomResponse> roomResponses = rooms.stream()
                .map(room -> RoomResponseMapper.toRoomResponse(room, currentTenants.get(room.getRoomId())))
                .toList();

        return new RoomListResponse(roomResponses);
    }

    /** 소유권 검증을 포함한 호실 단건 조회. */
    public RoomResponse getRoom(Long userId, Long roomId) {
        Room room = getAccessibleRoom(userId, roomId);
        Map<Long, Tenant> currentTenants = findCurrentTenants(userId, List.of(roomId));
        return RoomResponseMapper.toRoomResponse(room, currentTenants.get(roomId));
    }

    /**
     * 호실에 배정된 미삭제 임차인의 전체 계약 시간축을 내려준다.
     * {@code asOfDate}가 없으면 주입된 Clock의 오늘로 계약 상태를 판정한다.
     * billingPolicyEffectiveFromMonth는 이 기준일의 정책이 아니라 임차인의 최신 미삭제 정책 시작 월이며,
     * 정책 이력이 없으면 계약 시작 월이다.
     * 정렬은 CURRENT 우선, FUTURE startDate 오름차순, PAST startDate 내림차순이며
     * 같은 상태와 시작일의 동률은 tenantId 내림차순으로 결정적으로 풀어낸다.
     */
    public RoomTenantListResponse getRoomTenants(Long userId, Long roomId, LocalDate asOfDate) {
        Room room = getAccessibleRoom(userId, roomId);
        LocalDate effectiveAsOfDate = asOfDate != null ? asOfDate : LocalDate.now(clock);

        List<Tenant> tenants =
                tenantRepository.findAllByUserIdAndRoomIdAndDeletedAtIsNullOrderByStartDateDescTenantIdDesc(
                        userId, roomId);
        Map<Long, LocalDate> latestBillingPolicyMonths = findLatestBillingPolicyMonths(tenants);
        List<RoomTenantResponse> roomTenantResponses = tenants.stream()
                .map(tenant -> RoomResponseMapper.toRoomTenantResponse(
                        tenant,
                        room.getDisplayName(),
                        effectiveAsOfDate,
                        YearMonth.from(latestBillingPolicyMonths.getOrDefault(
                                        tenant.getTenantId(), tenant.getStartDate()))
                                .toString()))
                .sorted(this::compareRoomTenants)
                .toList();

        return new RoomTenantListResponse(effectiveAsOfDate, roomTenantResponses);
    }

    /** 공실 생성: 경로의 propertyId로 건물을 명시하고 임차인 없이 호실만 만든다. */
    @Transactional
    public Long createRoom(Long userId, Long propertyId, CreateRoomCommand request) {
        validatePropertyOwnership(userId, propertyId);
        if (roomRepository.existsByPropertyIdAndNameAndDeletedAtIsNull(propertyId, request.name())) {
            throw BusinessException.of(ErrorCode.ROOM_NAME_DUPLICATED);
        }

        Room room = Room.builder()
                .userId(userId)
                .propertyId(propertyId)
                .name(request.name())
                .build();
        saveRoom(room);

        return room.getRoomId();
    }

    /** 호실 이름 수정. 임차인은 roomId만 보관하므로 rooms.name 변경만으로 모든 조회 응답에 새 이름이 반영된다. */
    @Transactional
    public RoomResponse updateRoom(Long userId, Long roomId, UpdateRoomCommand request) {
        Room room = getAccessibleRoom(userId, roomId);
        if (!room.getDisplayName().equals(request.name())) {
            if (roomRepository.existsByPropertyIdAndNameAndDeletedAtIsNull(room.getPropertyId(), request.name())) {
                throw BusinessException.of(ErrorCode.ROOM_NAME_DUPLICATED);
            }
            room.rename(request.name());
            flushRoomChanges();
        }

        Map<Long, Tenant> currentTenants = findCurrentTenants(userId, List.of(roomId));
        return RoomResponseMapper.toRoomResponse(room, currentTenants.get(roomId));
    }

    /** 호실 soft delete: 미삭제 임차인이 참조 중이면 거부한다. 공실이 된 뒤에만 지울 수 있다. */
    @Transactional
    public void deleteRoom(Long userId, Long roomId) {
        Room room = getAccessibleRoomForUpdate(userId, roomId);
        if (tenantRepository.existsByRoomIdAndDeletedAtIsNull(roomId)) {
            throw BusinessException.of(ErrorCode.ROOM_HAS_TENANTS);
        }
        // 메모는 이력 보존을 위해 함께 삭제하지 않는다(납부 내역과 같은 취급). 호실이 지워지면 조회 경로가 없어 노출되지 않는다.
        recurringExpenseManager.endForRoom(roomId);
        room.markDeleted(LocalDateTime.now(clock));
    }

    /**
     * 임차인 생성·수정 경로가 호실 문자열(roomNumber)을 호실로 해석하는 진입점이다.
     * 기존 클라이언트가 호실 이름만 보내도 동작하도록 find-or-create로 흡수한다(가장 오래된 건물 fallback과 같은 호환 전략).
     * 건물 소유권 검증은 호출자가 이미 수행한 상태를 전제한다.
     */
    @Transactional
    public Room findOrCreateRoom(Long userId, Long propertyId, String roomName) {
        return roomRepository
                .findByPropertyIdAndNameAndDeletedAtIsNull(propertyId, roomName)
                .orElseGet(() -> upsertAndFindActiveRoom(userId, propertyId, roomName));
    }

    /** 주차면 재고와 무관하게 월주차 계약마다 고유한 Room을 만든다. 부모 소유권·잠금은 호출자가 확인한다. */
    @Transactional
    public Room createParkingRoom(Long userId, Long propertyId) {
        Room parkingRoom = Room.forParking(userId, propertyId);
        return roomRepository.saveAndFlush(parkingRoom);
    }

    /** 월주차의 자산 이동에서도 기존 roomId와 메모 연결을 유지한다. */
    @Transactional
    public Room moveParkingRoom(Long userId, Long roomId, Long propertyId) {
        Room room = getAccessibleRoomForUpdate(userId, roomId);
        if (!Objects.equals(room.getPropertyId(), propertyId)) {
            recurringExpenseManager.endForRoom(roomId);
        }
        room.moveParkingToProperty(propertyId);
        return room;
    }

    /** 임차인 API의 roomNumber 문자열을 기존 활성 호실로 해석한다. 없으면 아직 배정된 계약도 없으므로 빈 결과다. */
    public Optional<Room> findActiveRoom(Long propertyId, String roomName) {
        return roomRepository.findByPropertyIdAndNameAndDeletedAtIsNull(propertyId, roomName);
    }

    /** 건물 삭제 캐스케이드: 남아 있는 호실(공실)을 함께 soft delete한다. 메모 행은 이력으로 유지한다. */
    @Transactional
    public void deleteAllForProperty(Long propertyId) {
        List<Room> rooms = roomRepository.findAllActiveByPropertyIdForUpdate(propertyId);
        rooms.forEach(room -> {
            recurringExpenseManager.endForRoom(room.getRoomId());
            room.markDeleted(LocalDateTime.now(clock));
        });
    }

    /** 활성 호실을 잠금 조회한 뒤 소유권을 검증해 삭제·수정처럼 상태를 확인하고 바꾸는 흐름에 사용한다. */
    private Room getAccessibleRoomForUpdate(Long userId, Long roomId) {
        Room room = roomRepository
                .findByIdForUpdate(roomId)
                .filter(value -> !value.isDeleted())
                .orElseThrow(() -> BusinessException.of(ErrorCode.ROOM_NOT_FOUND));
        if (!Objects.equals(room.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.ROOM_FORBIDDEN);
        }
        return room;
    }

    /** 소유권 검증을 포함한 단건 조회: 같은 패키지의 RoomMemoManager가 메모 경로의 접근 관문으로 재사용한다. */
    public Room getAccessibleRoom(Long userId, Long roomId) {
        Room room = roomRepository
                .findByRoomIdAndDeletedAtIsNull(roomId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.ROOM_NOT_FOUND));
        if (!Objects.equals(room.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.ROOM_FORBIDDEN);
        }

        return room;
    }

    /** 오늘 계약 중인 임차인만 호실 ID로 묶어 목록의 현재 입주자 표시가 과거·예정 계약과 섞이지 않게 한다. */
    private Map<Long, Tenant> findCurrentTenants(Long userId, List<Long> roomIds) {
        LocalDate today = LocalDate.now(clock);
        // 승인한 중복 계약은 시작일, 생성 시각, ID가 가장 큰 계약을 대표로 정한다. 전체 계약과 수납은 각각 유지한다.
        Comparator<Tenant> representativeOrder = Comparator.comparing(Tenant::getStartDate)
                .thenComparing(Tenant::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(Tenant::getTenantId);
        List<Tenant> tenants = tenantRepository.findAllByUserIdAndRoomIdInAndDeletedAtIsNull(userId, roomIds);
        return tenants.stream()
                .filter(tenant -> tenant.isInContract(today))
                .collect(Collectors.toMap(
                        Tenant::getRoomId,
                        Function.identity(),
                        (a, b) -> representativeOrder.compare(a, b) >= 0 ? a : b));
    }

    /** 같은 호실의 동시 생성 요청을 upsert로 흡수하고 최종 활성 행을 재조회한다. 생성 후에도 행이 없으면 내부 정합성 오류로 처리한다. */
    private Room upsertAndFindActiveRoom(Long userId, Long propertyId, String roomName) {
        // 최초 조회 뒤 다른 요청이 같은 호실을 먼저 만들 수 있으므로 일반 save 대신 PostgreSQL upsert로 경합을 흡수한다.
        roomUpsertRepository.insertActiveIfAbsent(userId, propertyId, roomName);
        // 직접 생성했거나 동시 요청이 먼저 생성한 활성 호실을 동일하게 재조회해 호출자에게 반환한다.
        // 여기서 없다는 것은 요청한 호실이 원래 없는 404가 아니라, upsert 후 행이 존재해야 한다는 서버 내부 불변식 위반이기 때문에 500으로 처리한다.
        return roomRepository
                .findByPropertyIdAndNameAndDeletedAtIsNull(propertyId, roomName)
                .orElseThrow(() -> BusinessException.of(ErrorCode.INTERNAL_ERROR));
    }

    /** 임차인들의 가장 최근 청구 조건 적용월을 일괄 조회해 호실 계약 목록에서 개별 조회를 반복하지 않게 한다. */
    private Map<Long, LocalDate> findLatestBillingPolicyMonths(List<Tenant> tenants) {
        if (tenants.isEmpty()) {
            return Map.of();
        }
        List<Long> tenantIds = tenants.stream().map(Tenant::getTenantId).toList();
        List<TenantBillingPolicy> billingPolicies =
                tenantBillingPolicyRepository.findAllByTenantIdInAndDeletedAtIsNull(tenantIds);
        return billingPolicies.stream()
                .collect(Collectors.toMap(
                        policy -> policy.getTenantId(),
                        policy -> policy.getEffectiveFromMonth(),
                        (left, right) -> left.isAfter(right) ? left : right));
    }

    /** 현재·예정·과거 계약 순으로 정렬하고 예정은 가까운 시작일, 나머지는 최근 시작일을 우선한다. 동일하면 임차인 ID로 순서를 고정한다. */
    private int compareRoomTenants(RoomTenantResponse left, RoomTenantResponse right) {
        int statusComparison = Integer.compare(contractStatusRank(left), contractStatusRank(right));
        if (statusComparison != 0) {
            return statusComparison;
        }

        int startDateComparison = left.contractStatus() == ExternalTenantContractStatus.FUTURE
                ? left.startDate().compareTo(right.startDate())
                : right.startDate().compareTo(left.startDate());
        if (startDateComparison != 0) {
            return startDateComparison;
        }
        return right.tenantId().compareTo(left.tenantId());
    }

    /** 호실 계약 목록에서 현재 입주자를 먼저, 입주 예정자를 다음, 지난 계약을 마지막에 보여 주는 우선순위를 부여한다. */
    private int contractStatusRank(RoomTenantResponse tenant) {
        return switch (tenant.contractStatus()) {
            case CURRENT -> 0;
            case FUTURE -> 1;
            case PAST -> 2;
        };
    }

    /** 호실 생성·목록 조회 전에 건물 소유권을 확인해 타인의 건물 아래 호실을 조회하거나 만들지 못하게 한다. */
    private void validatePropertyOwnership(Long userId, Long propertyId) {
        Property property = propertyRepository
                .findByPropertyIdAndDeletedAtIsNull(propertyId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
        if (!Objects.equals(property.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
        }
    }

    /** 호실을 저장하고 즉시 제약 위반을 확인해 동일 건물 내 이름 충돌을 업무 오류로 변환한다. */
    private void saveRoom(Room room) {
        try {
            roomRepository.save(room);
            roomRepository.flush();
        } catch (DataIntegrityViolationException exception) {
            throw toRoomNameDuplicatedOrRethrow(exception);
        }
    }

    /** 호실 변경을 즉시 flush해 이름 중복 충돌을 트랜잭션 종료 전에 일관된 오류로 해석한다. */
    private void flushRoomChanges() {
        try {
            roomRepository.flush();
        } catch (DataIntegrityViolationException exception) {
            throw toRoomNameDuplicatedOrRethrow(exception);
        }
    }

    /** 활성 호실 이름 유니크 인덱스 위반(사전 검증을 비껴간 동시 요청)을 409로 변환한다. */
    private RuntimeException toRoomNameDuplicatedOrRethrow(DataIntegrityViolationException exception) {
        if (constraintViolationClassifier.matches(exception, ROOM_NAME_UNIQUE_INDEX)) {
            return BusinessException.of(ErrorCode.ROOM_NAME_DUPLICATED);
        }
        return exception;
    }
}

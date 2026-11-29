package com.landy.admin.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminRoom;
import com.landy.admin.global.config.AdminClockConfig;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminRoomRepository;
import com.landy.admin.infra.persistence.AdminRoomUpsertRepository;

/**
 * 관리자 임차인 등록·수정의 호실 해석(find-or-create)과 월주차 전용 호실 생성, 건물 삭제의 호실 정리를 담당한다.
 *
 * <p>불변식: 삭제되지 않은 임차인이 참조하는 호실은 삭제되지 않는다. 건물 삭제는 활성 임차인이 없을 때만 호실을 정리한다. 호실 행의
 * 모양(감사 시각 출처 포함)은 사용자 경로와 같아야 한다.
 */
@Component
@RequiredArgsConstructor
public class AdminRoomManager {

    private final AdminRoomRepository adminRoomRepository;
    private final AdminRoomUpsertRepository adminRoomUpsertRepository;
    private final AdminRecurringExpenseTerminator adminRecurringExpenseTerminator;

    @Qualifier(AdminClockConfig.ADMIN_CLOCK) private final Clock clock;

    /**
     * 호실 문자열을 같은 건물의 활성 호실로 해석하고 없으면 만든다. 건물 소유권 검증은 호출자가 이미 수행한 상태를 전제하며 호실
     * 소유자는 확인하지 않는다.
     */
    public AdminRoom findOrCreateRoom(Long userId, Long propertyId, String roomName) {
        return adminRoomRepository
                .findByPropertyIdAndNameAndDeletedAtIsNull(propertyId, roomName)
                .orElseGet(() -> upsertAndFindActiveRoom(userId, propertyId, roomName));
    }

    /** 주차면 재고와 무관하게 월주차 계약마다 고유한 무기명 호실을 만들고 즉시 저장한다. 부모 소유권·잠금은 호출자가 확인한다. */
    public AdminRoom createParkingRoom(Long userId, Long propertyId) {
        AdminRoom parkingRoom = AdminRoom.forParking(userId, propertyId);
        return adminRoomRepository.saveAndFlush(parkingRoom);
    }

    /** 건물 삭제 캐스케이드: 남은 호실을 잠근 순서대로 정기 지출을 종료하고 soft delete한다. 호실 메모는 이력으로 유지한다. */
    public void deleteAllForProperty(Long propertyId) {
        List<AdminRoom> rooms = adminRoomRepository.findAllActiveByPropertyIdForUpdate(propertyId);
        rooms.forEach(room -> {
            adminRecurringExpenseTerminator.endForRoom(room.getRoomId());
            room.markDeleted(LocalDateTime.now(clock));
        });
    }

    /**
     * 최초 조회 뒤 다른 요청이 같은 호실을 먼저 만들 수 있으므로 일반 저장 대신 upsert로 경합을 흡수하고 활성 행을 다시 읽는다.
     * upsert 뒤에도 행이 없으면 요청한 호실이 없는 404가 아니라 서버 내부 불변식 위반이므로 500으로 처리한다.
     */
    private AdminRoom upsertAndFindActiveRoom(Long userId, Long propertyId, String roomName) {
        adminRoomUpsertRepository.insertActiveIfAbsent(userId, propertyId, roomName);
        return adminRoomRepository
                .findByPropertyIdAndNameAndDeletedAtIsNull(propertyId, roomName)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.INTERNAL_ERROR));
    }
}

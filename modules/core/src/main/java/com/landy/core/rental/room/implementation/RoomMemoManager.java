package com.landy.core.rental.room.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.room.domain.entity.RoomMemo;
import com.landy.core.rental.room.infra.persistence.RoomMemoRepository;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.room.application.dto.CreateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.RoomMemoListResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoPinResponse;
import com.landy.usecases.rental.room.application.dto.RoomMemoResponse;
import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoCommand;
import com.landy.usecases.rental.room.application.dto.UpdateRoomMemoPinCommand;

/**
 * 호실 메모의 CRUD, 작성 시점 임차인 스냅샷, 고정 상태와 목록 정렬을 소유한다.
 * 메모는 호실 하위 경로로만 접근되므로
 * 모든 진입점이 RoomManager의 호실 소유권 검증(getAccessibleRoom)을 관문으로 먼저 통과한다.
 */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class RoomMemoManager {

    private static final int MAX_PAGE_SIZE = 100;

    private final RoomManager roomManager;
    private final RoomMemoRepository roomMemoRepository;
    private final TenantRepository tenantRepository;
    private final Clock clock;

    /**
     * 최근 고정 메모 우선·최신 작성순으로 조회한다. 클라이언트 정렬 조건은 고정 메모 노출 정책을 바꿀 수 없으며,
     * tenantSnapshot은 임차인의 현재 상태가 아니라 저장된 작성 시점 값 그대로 반환한다.
     */
    public RoomMemoListResponse getMemos(Long userId, Long roomId, PageQuery pageQuery) {
        roomManager.getAccessibleRoom(userId, roomId);
        Pageable memoPageable = toRoomMemoPageable(pageQuery);
        Slice<RoomMemo> memos = roomMemoRepository.findSliceByRoomIdAndDeletedAtIsNull(roomId, memoPageable);
        List<RoomMemoResponse> memoResponses =
                memos.stream().map(RoomResponseMapper::toRoomMemoResponse).toList();

        return new RoomMemoListResponse(memoResponses, memos.getNumber() + 1, memos.getSize(), memos.hasNext());
    }

    /**
     * 메모 작성. {@code tenantId}를 지정하면 그 임차인의 데이터를 작성 시점 스냅샷으로 복사 저장한다.
     * 클라이언트는 ID만 보내고 값은 서버가 복사하므로 스냅샷을 위·변조할 수 없다.
     * 재실 여부는 따지지 않는다. 계약이 끝난(하지만 삭제되지 않은) 직전 임차인 첨부도 유효한 사용례다.
     */
    @Transactional
    public Long createMemo(Long userId, Long roomId, CreateRoomMemoCommand command) {
        roomManager.getAccessibleRoom(userId, roomId);
        Tenant tenant = command.tenantId() == null ? null : getAttachableTenant(userId, roomId, command.tenantId());

        RoomMemo newMemo = toRoomMemo(userId, roomId, command.content(), tenant);
        RoomMemo memo = roomMemoRepository.save(newMemo);

        return memo.getRoomMemoId();
    }

    /** 메모 내용 수정. 세입자 스냅샷은 작성 시점 기록이므로 갱신하지 않는다. */
    @Transactional
    public RoomMemoResponse updateMemo(Long userId, Long roomId, Long roomMemoId, UpdateRoomMemoCommand command) {
        roomManager.getAccessibleRoom(userId, roomId);
        RoomMemo memo = getAccessibleMemo(userId, roomId, roomMemoId);
        memo.updateContent(command.content());

        return RoomResponseMapper.toRoomMemoResponse(memo);
    }

    /** 동일 목표 상태 요청은 기존 pinnedAt을 유지하고, 해제 후 다시 고정하면 새로운 고정 시각을 기록한다. */
    @Transactional
    public RoomMemoPinResponse updateMemoPin(
            Long userId, Long roomId, Long roomMemoId, UpdateRoomMemoPinCommand command) {
        roomManager.getAccessibleRoom(userId, roomId);
        RoomMemo memo = getAccessibleMemo(userId, roomId, roomMemoId);
        if (command.pinned()) {
            memo.pin(LocalDateTime.now(clock));
        } else {
            memo.unpin();
        }

        return new RoomMemoPinResponse(memo.getRoomMemoId(), memo.getPinnedAt());
    }

    /** 메모를 soft delete한다. 고정 메모도 동일하게 목록에서 제외되며 호실·임차인 이력은 변경하지 않는다. */
    @Transactional
    public void deleteMemo(Long userId, Long roomId, Long roomMemoId) {
        roomManager.getAccessibleRoom(userId, roomId);
        RoomMemo memo = getAccessibleMemo(userId, roomId, roomMemoId);
        memo.markDeleted(LocalDateTime.now(clock));
    }

    /** 사용자·호실·메모 ID를 함께 조건으로 조회해 다른 호실이나 다른 사용자의 메모를 경로 ID만으로 조작하지 못하게 한다. */
    private RoomMemo getAccessibleMemo(Long userId, Long roomId, Long roomMemoId) {
        return roomMemoRepository
                .findByUserIdAndRoomIdAndRoomMemoIdAndDeletedAtIsNull(userId, roomId, roomMemoId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.ROOM_MEMO_NOT_FOUND));
    }

    /** 공용 페이징 입력을 메모 저장소 요청으로 변환하고 최대 조회 크기를 제한한다. */
    private Pageable toRoomMemoPageable(PageQuery pageQuery) {
        int clampedSize = Math.min(pageQuery.size(), MAX_PAGE_SIZE);
        return PageRequest.of(pageQuery.pageIndex(), clampedSize);
    }

    /** 메모에 연결할 임차인이 같은 사용자와 같은 호실에 속하는지 확인해 무관한 계약 정보가 메모에 복사되지 않게 한다. */
    private Tenant getAttachableTenant(Long userId, Long roomId, Long tenantId) {
        Tenant tenant = tenantRepository
                .findByTenantIdAndDeletedAtIsNull(tenantId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.TENANT_NOT_FOUND));
        if (!Objects.equals(tenant.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
        }
        if (!Objects.equals(tenant.getRoomId(), roomId)) {
            throw BusinessException.of(ErrorCode.ROOM_TENANT_MISMATCH);
        }

        return tenant;
    }

    /** 일반 메모를 만들거나 연결 임차인의 계약 정보를 스냅샷으로 남긴다. 이후 계약이 바뀌어도 작성 당시 맥락을 확인할 수 있게 한다. */
    private RoomMemo toRoomMemo(Long userId, Long roomId, String content, Tenant tenant) {
        if (tenant == null) {
            return RoomMemo.builder()
                    .userId(userId)
                    .roomId(roomId)
                    .content(content)
                    .build();
        }
        return RoomMemo.builder()
                .userId(userId)
                .roomId(roomId)
                .content(content)
                .tenantId(tenant.getTenantId())
                .tenantName(tenant.getName())
                .tenantPhone(tenant.getPhone())
                .rentPrice(tenant.getRentPrice())
                .maintenanceFee(tenant.getMaintenanceFee())
                .depositAmount(tenant.getDepositAmount())
                .paymentDay(tenant.getPaymentDay())
                .billingTiming(tenant.getBillingTiming())
                .rentBillingCycle(tenant.getRentBillingCycle())
                .contractStartDate(tenant.getStartDate())
                .contractEndDate(tenant.getEndDate())
                .build();
    }
}

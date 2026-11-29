package com.landy.admin.implementation;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.domain.entity.AdminRoom;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminRoomRepository;

/**
 * 임차인의 호실 논리 FK를 관리자 응답의 호실 표시명으로 바꾼다.
 *
 * <p>활성 임차인이 참조하는 활성 호실은 반드시 있어야 하므로 누락은 요청 오류(404)가 아니라 내부 정합성 오류(500)로 다룬다. 사용자
 * 경로와 같은 판정이라 관리자 응답 상태도 같다.
 */
@Component
@RequiredArgsConstructor
public class AdminRoomNameReader {

    private final AdminRoomRepository adminRoomRepository;

    /** 활성 호실 하나의 표시명을 조회한다. 없으면 내부 정합성 오류다. */
    public String resolve(Long roomId) {
        return adminRoomRepository
                .findByRoomIdAndDeletedAtIsNull(roomId)
                .map(AdminRoom::getDisplayName)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.INTERNAL_ERROR));
    }
}

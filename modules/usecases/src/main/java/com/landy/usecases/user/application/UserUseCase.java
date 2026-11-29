package com.landy.usecases.user.application;

import com.landy.usecases.user.application.dto.UpdateNotificationSettingsCommand;
import com.landy.usecases.user.application.dto.UserNotificationSettingsResponse;
import com.landy.usecases.user.application.dto.UserResponse;
import com.landy.usecases.user.application.dto.UserWithdrawalCommand;

/** 본인 정보·알림 설정 조회와 온보딩 완료·설정 변경·탈퇴를 제공하는 공개 계약이다. */
public interface UserUseCase {

    /**
     * 세션 복원을 포함한 본인 정보 조회가 성공한 뒤 사용자 상태 동기화의 계기를 제공한다.
     * 활성 사용자가 없으면 이벤트 없이 실패하고, 이벤트는 같은 읽기 트랜잭션이 끝난 뒤 리스너에 전달된다.
     */
    UserResponse getMe(Long userId);

    /** 외부 Apple 토큰 철회를 감싸는 트랜잭션을 열지 않는다. 로컬 삭제가 자체 트랜잭션을 연다. */
    void deleteMe(Long userId);

    /** 선택 의견을 검증한 뒤 기존 탈퇴와 같은 원자적 로컬 삭제에 함께 기록한다. */
    void deleteMe(Long userId, UserWithdrawalCommand command);

    /**
     * 활성 사용자를 확인한 뒤 온보딩 완료 상태를 같은 쓰기 트랜잭션에 반영한다.
     */
    void completeOnboarding(Long userId);

    /**
     * 활성 계정의 알림 설정을 읽기 트랜잭션에서 조회해 본인 설정 응답으로 반환한다.
     */
    UserNotificationSettingsResponse getNotificationSettings(Long userId);

    /** 알림 설정 부분 수정: null 필드는 기존 값을 유지한다. */
    UserNotificationSettingsResponse updateNotificationSettings(Long userId, UpdateNotificationSettingsCommand command);
}

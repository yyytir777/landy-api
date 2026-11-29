package com.landy.core.user.implementation;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.event.UserProfileLoadedEvent;

/**
 * 활성 프로필 조회가 끝난 사용자에 대해 상태 동기화 계기가 되는 이벤트를 발행한다.
 * 조회는 {@link UserReader}가 맡고, 이 작업은 조회에 부수효과를 숨기지 않도록 발행만 드러낸다.
 * 호출자 트랜잭션 안에서 발행하므로 리스너는 그 트랜잭션이 커밋된 뒤 실행된다.
 */
@Component
@RequiredArgsConstructor
public class UserProfileLoadedEventPublisher {

    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 조회에 성공한 사용자 ID로 상태 동기화 이벤트를 발행해 후속 처리를 조회 로직에서 분리한다.
     */
    public void publish(User user) {
        UserProfileLoadedEvent event = new UserProfileLoadedEvent(user.getUserId());
        applicationEventPublisher.publishEvent(event);
    }
}

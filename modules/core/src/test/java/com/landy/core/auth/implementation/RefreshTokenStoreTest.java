package com.landy.core.auth.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.auth.application.dto.RefreshTokenRotationStatus;
import com.landy.core.auth.domain.entity.RefreshToken;
import com.landy.core.auth.infra.persistence.RefreshTokenRepository;
import com.landy.core.fixture.RefreshTokenFixture;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class RefreshTokenStoreTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Instant NOW = Instant.parse("2026-08-07T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, SEOUL);

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private User user;

    @Test
    void save_storesRefreshTokenWithUserIdAndExpiration() {
        RefreshTokenStore store = new RefreshTokenStore(refreshTokenRepository, userRepository, CLOCK);
        Date expiresAt = Date.from(NOW.plusSeconds(60));
        when(userRepository.findActiveByUserIdForUpdate(1L)).thenReturn(Optional.of(user));

        store.save("refresh", 1L, expiresAt);

        verify(refreshTokenRepository)
                .upsertActiveToken(1L, "refresh", LocalDateTime.ofInstant(expiresAt.toInstant(), SEOUL));
    }

    @Test
    void save_doesNotStoreExpiredToken() {
        RefreshTokenStore store = new RefreshTokenStore(refreshTokenRepository, userRepository, CLOCK);
        Date expiresAt = Date.from(NOW.minusSeconds(1));

        store.save("refresh", 1L, expiresAt);

        verifyNoInteractions(refreshTokenRepository);
    }

    @Test
    void save_doesNotIssueRefreshTokenAfterUserDeletion() {
        RefreshTokenStore store = new RefreshTokenStore(refreshTokenRepository, userRepository, CLOCK);
        when(userRepository.findActiveByUserIdForUpdate(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> store.save("refresh", 1L, Date.from(NOW.plusSeconds(60))))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);

        verifyNoInteractions(refreshTokenRepository);
    }

    @Test
    void rotate_activeTokenForDeletedUserPreservesUserNotFoundContract() {
        RefreshTokenStore store = new RefreshTokenStore(refreshTokenRepository, userRepository, CLOCK);
        RefreshToken token = RefreshTokenFixture.create(99L, "orphan", future(60));
        when(userRepository.findByUserIdForUpdate(99L)).thenReturn(Optional.of(user));
        when(user.isDeleted()).thenReturn(true);
        when(refreshTokenRepository.findActiveForUpdate("orphan", 99L)).thenReturn(Optional.of(token));

        assertThat(store.rotate("orphan", 99L, "new-refresh", Date.from(NOW.plusSeconds(60))))
                .isEqualTo(RefreshTokenRotationStatus.USER_NOT_FOUND);

        assertThat(token.isDeleted()).isFalse();
        verify(refreshTokenRepository, never())
                .upsertActiveToken(
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any());
    }

    private LocalDateTime future(long seconds) {
        return LocalDateTime.ofInstant(NOW.plusSeconds(seconds), SEOUL);
    }
}

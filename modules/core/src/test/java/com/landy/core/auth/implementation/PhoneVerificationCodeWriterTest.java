package com.landy.core.auth.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import com.landy.core.auth.domain.entity.PhoneVerification;
import com.landy.core.auth.infra.persistence.PhoneVerificationRepository;
import com.landy.core.fixture.UserFixture;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

@ExtendWith(MockitoExtension.class)
class PhoneVerificationCodeWriterTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Instant NOW = Instant.parse("2026-08-07T03:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, SEOUL);
    private static final long TTL_MILLIS = 180000L;

    @Mock
    private PhoneVerificationRepository phoneVerificationRepository;

    @Mock
    private UserRepository userRepository;

    private PhoneVerificationCodeWriter phoneVerificationCodeWriter;
    private User user;

    @BeforeEach
    void setUp() {
        phoneVerificationCodeWriter =
                new PhoneVerificationCodeWriter(phoneVerificationRepository, userRepository, CLOCK);
        user = UserFixture.builder().userId(10L).userStatus(UserStatus.DRAFT).build();
        when(userRepository.findActiveByUserIdForUpdate(10L)).thenReturn(Optional.of(user));
    }

    @Test
    @DisplayName("기존 인증코드가 없으면 전달받은 코드와 유효기간으로 새 코드를 저장한다")
    void replaceCode_withoutPreviousCode_storesNewCode() {
        when(phoneVerificationRepository.findActiveByUserId(10L)).thenReturn(Optional.empty());

        phoneVerificationCodeWriter.replaceCode(user.getUserId(), user.getPhone(), "012345", TTL_MILLIS);

        ArgumentCaptor<PhoneVerification> captor = ArgumentCaptor.forClass(PhoneVerification.class);
        verify(phoneVerificationRepository).save(captor.capture());
        assertNewCode(captor.getValue());
    }

    @ParameterizedTest
    @ValueSource(longs = {60, -60})
    @DisplayName("기존 코드의 만료 여부와 관계없이 비활성화를 flush한 뒤 새 코드를 저장한다")
    void replaceCode_withPreviousCode_flushesDeletionBeforeInsert(long remainingSeconds) {
        PhoneVerification previous = PhoneVerification.create(
                10L, user.getPhone(), "111111", LocalDateTime.ofInstant(NOW.plusSeconds(remainingSeconds), SEOUL));
        when(phoneVerificationRepository.findActiveByUserId(10L)).thenReturn(Optional.of(previous));
        // flush 시점에 이미 삭제 상태여야 활성 코드 유니크 인덱스와 충돌하지 않는다.
        doAnswer(invocation -> {
                    assertThat(previous.getDeletedAt()).isEqualTo(LocalDateTime.ofInstant(NOW, SEOUL));
                    return null;
                })
                .when(phoneVerificationRepository)
                .flush();

        phoneVerificationCodeWriter.replaceCode(user.getUserId(), user.getPhone(), "012345", TTL_MILLIS);

        InOrder order = inOrder(userRepository, phoneVerificationRepository);
        order.verify(userRepository).findActiveByUserIdForUpdate(10L);
        order.verify(phoneVerificationRepository).findActiveByUserId(10L);
        order.verify(phoneVerificationRepository).flush();
        ArgumentCaptor<PhoneVerification> captor = ArgumentCaptor.forClass(PhoneVerification.class);
        order.verify(phoneVerificationRepository).save(captor.capture());
        assertNewCode(captor.getValue());
    }

    @Test
    @DisplayName("기존 코드 비활성화 반영이 실패하면 새 코드 저장을 시도하지 않는다")
    void replaceCode_whenFlushFails_doesNotInsertNewCode() {
        PhoneVerification previous = PhoneVerification.create(
                10L, user.getPhone(), "111111", LocalDateTime.ofInstant(NOW.plusSeconds(60), SEOUL));
        when(phoneVerificationRepository.findActiveByUserId(10L)).thenReturn(Optional.of(previous));
        DataIntegrityViolationException exception = new DataIntegrityViolationException("flush failed");
        doThrow(exception).when(phoneVerificationRepository).flush();

        assertThatThrownBy(() -> phoneVerificationCodeWriter.replaceCode(
                        user.getUserId(), user.getPhone(), "012345", TTL_MILLIS))
                .isSameAs(exception);

        verify(phoneVerificationRepository, never()).save(any(PhoneVerification.class));
    }

    @Test
    @DisplayName("발송 중 탈퇴한 사용자에게 새 인증코드를 저장하지 않는다")
    void replaceCode_withoutActiveUser_rejectsWithoutChangingCode() {
        when(userRepository.findActiveByUserIdForUpdate(10L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> phoneVerificationCodeWriter.replaceCode(10L, user.getPhone(), "012345", TTL_MILLIS))
                .isInstanceOf(BusinessException.class)
                .extracting(exception -> ((BusinessException) exception).getErrorCode())
                .isEqualTo(ErrorCode.USER_NOT_FOUND);
        verifyNoInteractions(phoneVerificationRepository);
    }

    private void assertNewCode(PhoneVerification verification) {
        assertThat(verification.getUserId()).isEqualTo(10L);
        assertThat(verification.getPhone()).isEqualTo("010-1234-5678");
        assertThat(verification.getCode()).isEqualTo("012345");
        assertThat(verification.getExpiresAt())
                .isEqualTo(LocalDateTime.ofInstant(NOW, SEOUL).plusMinutes(3));
        assertThat(verification.getAttempts()).isZero();
        assertThat(verification.isActive(LocalDateTime.ofInstant(NOW, SEOUL))).isTrue();
    }
}

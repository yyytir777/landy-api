package com.landy.core.auth.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.landy.core.auth.domain.entity.AppleCredential;
import com.landy.core.auth.infra.persistence.AppleCredentialRepository;
import com.landy.core.fixture.UserFixture;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.core.user.infra.persistence.UserRepository;

@ExtendWith(MockitoExtension.class)
class AppleCredentialReaderTest {

    @Mock
    private AppleCredentialRepository appleCredentialRepository;

    @Mock
    private UserRepository userRepository;

    private AppleCredentialReader reader;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        reader = new AppleCredentialReader(appleCredentialRepository, userRepository);
    }

    @Test
    @DisplayName("Apple subject로 active credential과 사용자를 조회한다")
    void findActiveUserBySubjectReturnsLinkedUser() {
        AppleCredential credential = AppleCredential.create(10L, "apple-subject", "encrypted");
        User user = appleUser(10L, UserStatus.VERIFIED);
        when(appleCredentialRepository.findBySubjectAndDeletedAtIsNull("apple-subject"))
                .thenReturn(Optional.of(credential));
        when(userRepository.findByUserIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(user));

        assertThat(reader.findActiveUserBySubject("apple-subject")).isSameAs(user);
    }

    @Test
    @DisplayName("처음 보는 Apple subject는 사용자를 찾지 못한 것으로 반환한다")
    void findActiveUserBySubjectReturnsNullWhenCredentialMissing() {
        when(appleCredentialRepository.findBySubjectAndDeletedAtIsNull("new-subject"))
                .thenReturn(Optional.empty());

        assertThat(reader.findActiveUserBySubject("new-subject")).isNull();
        verify(userRepository, never()).findByUserIdAndDeletedAtIsNull(any());
    }

    private User appleUser(Long userId, UserStatus status) {
        return UserFixture.builder()
                .userId(userId)
                .provider(OAuthProvider.APPLE)
                .userStatus(status)
                .build();
    }
}

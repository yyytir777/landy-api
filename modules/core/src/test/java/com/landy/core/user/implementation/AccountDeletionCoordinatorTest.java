package com.landy.core.user.implementation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landy.core.fixture.UserFixture;
import com.landy.core.global.account.UserDataLifecycle;
import com.landy.core.user.domain.entity.User;

class AccountDeletionCoordinatorTest {

    @Test
    void invokesEveryContextBeforeDeletingUser() {
        List<String> calls = new ArrayList<>();
        AccountDeletionCoordinator coordinator = new AccountDeletionCoordinator(
                List.of(lifecycle("contract", calls), lifecycle("rental", calls), lifecycle("notification", calls)),
                new com.landy.core.user.implementation.UserWriter(java.time.Clock.systemUTC()));
        User user = UserFixture.builder().userId(1L).build();

        coordinator.delete(user);

        assertThat(calls).containsExactly("contract:1", "rental:1", "notification:1");
        assertThat(user.isDeleted()).isTrue();
    }

    @Test
    void doesNotDeleteUserWhenContextCleanupFails() {
        UserDataLifecycle failing = new UserDataLifecycle() {
            @Override
            public String context() {
                return "contract";
            }

            @Override
            public void deleteForUser(Long userId) {
                throw new IllegalStateException("cleanup failed");
            }
        };
        User user = UserFixture.builder().userId(1L).build();
        AccountDeletionCoordinator coordinator = new AccountDeletionCoordinator(
                List.of(failing), new com.landy.core.user.implementation.UserWriter(java.time.Clock.systemUTC()));

        assertThatThrownBy(() -> coordinator.delete(user)).isInstanceOf(IllegalStateException.class);
        assertThat(user.isDeleted()).isFalse();
    }

    @Test
    void rejectsDuplicateContextOwners() {
        List<String> calls = new ArrayList<>();
        assertThatThrownBy(() -> new AccountDeletionCoordinator(
                        List.of(lifecycle("rental", calls), lifecycle("rental", calls)),
                        new com.landy.core.user.implementation.UserWriter(java.time.Clock.systemUTC())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("rental");
    }

    private UserDataLifecycle lifecycle(String context, List<String> calls) {
        return new UserDataLifecycle() {
            @Override
            public String context() {
                return context;
            }

            @Override
            public void deleteForUser(Long userId) {
                calls.add(context + ":" + userId);
            }
        };
    }
}

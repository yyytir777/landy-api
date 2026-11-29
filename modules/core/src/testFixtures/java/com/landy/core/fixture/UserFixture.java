package com.landy.core.fixture;

import java.time.LocalDateTime;

import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;

public final class UserFixture {

    private UserFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long userId;
        private String phone = "010-1234-5678";
        private OAuthProvider provider = OAuthProvider.KAKAO;
        private String email = "user@example.com";
        private UserStatus userStatus = UserStatus.DRAFT;
        private Boolean notifyDue = true;
        private Boolean notifyOverdue = true;
        private Boolean notifyContractExpiry = true;
        private Boolean notifyContractStart = false;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
        private LocalDateTime deletedAt;

        private Builder() {}

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder phone(String phone) {
            this.phone = phone;
            return this;
        }

        public Builder provider(OAuthProvider provider) {
            this.provider = provider;
            return this;
        }

        public Builder email(String email) {
            this.email = email;
            return this;
        }

        public Builder userStatus(UserStatus userStatus) {
            this.userStatus = userStatus;
            return this;
        }

        public Builder notifyDue(Boolean notifyDue) {
            this.notifyDue = notifyDue;
            return this;
        }

        public Builder notifyOverdue(Boolean notifyOverdue) {
            this.notifyOverdue = notifyOverdue;
            return this;
        }

        public Builder notifyContractExpiry(Boolean notifyContractExpiry) {
            this.notifyContractExpiry = notifyContractExpiry;
            return this;
        }

        public Builder notifyContractStart(Boolean notifyContractStart) {
            this.notifyContractStart = notifyContractStart;
            return this;
        }

        public Builder createdAt(LocalDateTime createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public Builder updatedAt(LocalDateTime updatedAt) {
            this.updatedAt = updatedAt;
            return this;
        }

        public Builder deletedAt(LocalDateTime deletedAt) {
            this.deletedAt = deletedAt;
            return this;
        }

        public User build() {
            User user = User.builder()
                    .phone(phone)
                    .provider(provider)
                    .email(email)
                    .userStatus(userStatus)
                    .build();
            FixtureReflectionSupport.setField(user, "userId", userId);
            FixtureReflectionSupport.setField(user, "notifyDue", notifyDue);
            FixtureReflectionSupport.setField(user, "notifyOverdue", notifyOverdue);
            FixtureReflectionSupport.setField(user, "notifyContractExpiry", notifyContractExpiry);
            FixtureReflectionSupport.setField(user, "notifyContractStart", notifyContractStart);
            FixtureReflectionSupport.setBaseFields(user, createdAt, updatedAt, deletedAt);
            return user;
        }
    }
}

package com.landy.core.user.implementation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.landy.core.fixture.UserFixture;
import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;
import com.landy.usecases.user.application.dto.UserResponse;
import com.landy.usecases.user.application.type.ExternalOAuthProvider;

class UserContractMapperTest {

    @ParameterizedTest
    @EnumSource(ExternalOAuthProvider.class)
    void publicProviderRetainsTheDomainIdentity(ExternalOAuthProvider contract) {
        OAuthProvider provider = UserContractMapper.toDomain(contract);

        assertThat(provider.name()).isEqualTo(contract.name());
    }

    @ParameterizedTest
    @EnumSource(UserStatus.class)
    void domainStatusMapsToTheSamePublicStatus(UserStatus status) {
        assertThat(UserContractMapper.toContract(status).name()).isEqualTo(status.name());
    }

    @ParameterizedTest
    @EnumSource(UserStatus.class)
    void profileKeepsSerializedStatusAndPhoneVerificationMeaning(UserStatus status) {
        User user = UserFixture.builder().userId(7L).userStatus(status).build();

        UserResponse response = UserResponseMapper.toUserResponse(user);
        JsonNode json = JsonMapper.builder().build().valueToTree(response);

        assertThat(json.get("userStatus").asString()).isEqualTo(status.name());
        assertThat(response.phoneVerified()).isEqualTo(status != UserStatus.DRAFT);
    }

    @Test
    void missingContractEnumsRemainMissingInEitherDirection() {
        assertThat(UserContractMapper.toDomain((ExternalOAuthProvider) null)).isNull();
        assertThat(UserContractMapper.toContract((UserStatus) null)).isNull();
    }
}

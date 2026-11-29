package com.landy.admin.infra.googleads;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;

import org.junit.jupiter.api.Test;

class AdminGoogleAdsCredentialCipherTest {
    private final AdminGoogleAdsCredentialCipher cipher =
            new AdminGoogleAdsCredentialCipher(Base64.getEncoder().encodeToString(new byte[32]));

    @Test
    void persistsRandomizedCiphertextAndBindsItToTheClientAndAccount() {
        String first = cipher.encrypt("refresh-secret", "client:1234567890");
        String second = cipher.encrypt("refresh-secret", "client:1234567890");
        assertThat(first).doesNotContain("refresh-secret").isNotEqualTo(second);
        assertThat(new AdminGoogleAdsCredentialCipher(Base64.getEncoder().encodeToString(new byte[32]))
                        .decrypt(first, "client:1234567890"))
                .isEqualTo("refresh-secret");
        assertThatThrownBy(() -> cipher.decrypt(first, "other-client:1234567890"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsTamperingWrongKeyAndInvalidConfigurationWithoutEchoingTokens() {
        String encrypted = cipher.encrypt("refresh-secret", "identity");
        assertThatThrownBy(() ->
                        cipher.decrypt(encrypted.substring(0, encrypted.length() - 8) + "AAAAAAAA", "identity"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("refresh-secret");
        byte[] other = new byte[32];
        other[0] = 1;
        assertThatThrownBy(() -> new AdminGoogleAdsCredentialCipher(
                                Base64.getEncoder().encodeToString(other))
                        .decrypt(encrypted, "identity"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdminGoogleAdsCredentialCipher("").encrypt("refresh-secret", "identity"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("refresh-secret");
    }
}

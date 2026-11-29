package com.landy.core.auth.infra.apple;

public record AppleProperties(
        String clientId, String teamId, String keyId, String privateKeyBase64, String tokenEncryptionKey) {

    public AppleProperties {
        requireText(clientId, "client id");
        requireText(teamId, "team id");
        requireText(keyId, "key id");
        requireText(privateKeyBase64, "private key");
        requireText(tokenEncryptionKey, "token encryption key");
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Apple " + name + " must not be blank");
        }
    }
}

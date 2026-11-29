package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Base64;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.googleads.AdminGoogleAdsCredentialCipher;
import com.landy.admin.infra.persistence.AdminGoogleAdsCredentialRepository;

class AdminGoogleAdsCredentialControllerTest {
    private static final String SECRET = "test-server-only-secret-at-least-32-characters";
    private final AdminGoogleAdsCredentialRepository repository = mock(AdminGoogleAdsCredentialRepository.class);
    private final AdminGoogleAdsCredentialCipher cipher =
            new AdminGoogleAdsCredentialCipher(Base64.getEncoder().encodeToString(new byte[32]));
    private final AdminGoogleAdsCredentialController controller =
            new AdminGoogleAdsCredentialController(repository, cipher, SECRET);

    @Test
    void browserCannotReadOrReplaceTokensWithoutTheServerSecret() {
        assertThatThrownBy(() -> controller.read(null, "client", "1234567890", 1L))
                .isInstanceOf(AdminException.class);
        assertThatThrownBy(() -> controller.write("wrong", request(), 1L)).isInstanceOf(AdminException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void storesOnlyCiphertextAndReturnsNoTokenFromTheSaveResponse() {
        var response = controller.write(SECRET, request(), 7L);
        ArgumentCaptor<String> encrypted = ArgumentCaptor.forClass(String.class);
        verify(repository).save(anyString(), encrypted.capture(), eq(7L));
        assertThat(encrypted.getValue()).doesNotContain("refresh-secret");
        assertThat(response.getStatusCode().value()).isEqualTo(204);
        assertThat(response.getBody()).isNull();
        assertThat(request().toString()).doesNotContain("refresh-secret");
    }

    @Test
    void serverReadsSavedTokenAfterANewControllerIsCreated() {
        controller.write(SECRET, request(), 7L);
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> encrypted = ArgumentCaptor.forClass(String.class);
        verify(repository).save(key.capture(), encrypted.capture(), eq(7L));
        when(repository.find(key.getValue())).thenReturn(Optional.of(encrypted.getValue()));
        var reloaded = new AdminGoogleAdsCredentialController(repository, cipher, SECRET)
                .read(SECRET, "client", "1234567890", 7L)
                .getBody();
        assertThat(reloaded).isNotNull();
        assertThat(reloaded.refreshToken()).isEqualTo("refresh-secret");
        assertThat(reloaded.actingAdminId()).isEqualTo("7");
        assertThat(reloaded.toString()).doesNotContain("refresh-secret");
    }

    private static AdminGoogleAdsCredentialController.SaveCredential request() {
        return new AdminGoogleAdsCredentialController.SaveCredential("client", "1234567890", "refresh-secret");
    }
}

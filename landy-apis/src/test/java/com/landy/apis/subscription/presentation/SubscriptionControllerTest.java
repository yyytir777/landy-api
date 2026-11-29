package com.landy.apis.subscription.presentation;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.subscription.application.SubscriptionUseCase;
import com.landy.usecases.subscription.application.SubscriptionWebhookUseCase;
import com.landy.usecases.subscription.application.dto.RevenueCatWebhookCommand;
import com.landy.usecases.subscription.application.dto.SubscriptionIdentityResponse;
import com.landy.usecases.subscription.application.dto.SubscriptionResponse;
import com.landy.usecases.subscription.application.dto.SubscriptionSyncResult;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

@ExtendWith(MockitoExtension.class)
class SubscriptionControllerTest {
    @Mock
    private SubscriptionUseCase subscriptions;

    @Mock
    private SubscriptionWebhookUseCase webhooks;

    @Mock
    private AuthUseCase auth;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(
                        new SubscriptionController(subscriptions), new RevenueCatWebhookController(webhooks))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .addMappedInterceptors(new String[] {"/v1/me/subscription/**"}, new AuthInterceptor(auth))
                .build();
    }

    @Test
    void identityUsesAuthenticatedAccountOnly() throws Exception {
        when(auth.authenticate("access", false)).thenReturn(42L);
        when(subscriptions.getIdentity(42L))
                .thenReturn(new SubscriptionIdentityResponse("a94c0df5-3fe3-466d-9007-41413d9a1412"));
        mvc.perform(get("/v1/me/subscription/identity").header(HttpHeaders.AUTHORIZATION, "Bearer access"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appUserId").value("a94c0df5-3fe3-466d-9007-41413d9a1412"));
        verify(subscriptions).getIdentity(42L);
    }

    @Test
    void pendingSyncReturns202WithRetryAfterAndRequestKey() throws Exception {
        when(auth.authenticate("access", false)).thenReturn(42L);
        when(subscriptions.synchronize(42L, "purchase-1")).thenReturn(new SubscriptionSyncResult(true, pro()));
        mvc.perform(post("/v1/me/subscription/sync")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer access")
                        .header("Idempotency-Key", "purchase-1"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Retry-After", "3"))
                .andExpect(jsonPath("$.effectiveAccess.active").value(true));
        verify(subscriptions).synchronize(42L, "purchase-1");
    }

    @Test
    void webhookPassesUnchangedRawBytesAndItsOwnCredentials() throws Exception {
        byte[] body = "{\n  \"event\": {\"id\":\"one\"}\n}".getBytes(StandardCharsets.UTF_8);
        mvc.perform(post("/webhooks/revenuecat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body)
                        .header(HttpHeaders.AUTHORIZATION, "external-token")
                        .header("X-RevenueCat-Webhook-Signature", "t=1,v1=abc"))
                .andExpect(status().isOk());
        ArgumentCaptor<RevenueCatWebhookCommand> command = ArgumentCaptor.forClass(RevenueCatWebhookCommand.class);
        verify(webhooks).accept(command.capture());
        org.assertj.core.api.Assertions.assertThat(command.getValue().rawBody()).isEqualTo(body);
        org.assertj.core.api.Assertions.assertThat(command.getValue().authorization())
                .isEqualTo("external-token");
        verifyNoInteractions(auth);
    }

    @Test
    void oversizedWebhookIsRejectedBeforeUseCaseInvocation() throws Exception {
        mvc.perform(post("/webhooks/revenuecat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new byte[1024 * 1024 + 1]))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("/problems/revenuecat-webhook-invalid"));
        verifyNoInteractions(webhooks);
    }

    private static SubscriptionResponse pro() {
        return new SubscriptionResponse(
                new SubscriptionResponse.EffectiveAccess(
                        "PRO", true, true, null, null, "VERIFIED", List.of("REVENUECAT", "SERVER_GRANT")),
                List.of(new SubscriptionResponse.StoreSubscription(
                        "ANNUAL",
                        "PLAY_STORE",
                        "ACTIVE",
                        "WILL_RENEW",
                        Instant.parse("2027-10-06T00:00:00Z"),
                        Instant.parse("2027-10-06T00:00:00Z"),
                        "https://play.google.com/store/account/subscriptions",
                        "PRODUCTION")),
                new SubscriptionResponse.SyncState("PENDING", null));
    }
}

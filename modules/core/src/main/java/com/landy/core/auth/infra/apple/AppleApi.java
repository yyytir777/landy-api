package com.landy.core.auth.infra.apple;

import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import com.fasterxml.jackson.annotation.JsonProperty;

@HttpExchange(url = "https://appleid.apple.com")
public interface AppleApi {

    @GetExchange("/auth/keys")
    JwkSet keys();

    @PostExchange(url = "/auth/token", contentType = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    TokenResponse exchange(@RequestBody MultiValueMap<String, String> form);

    @PostExchange(url = "/auth/revoke", contentType = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    void revoke(@RequestBody MultiValueMap<String, String> form);

    record TokenResponse(@JsonProperty("refresh_token") String refreshToken) {}

    record JwkSet(List<Jwk> keys) {}

    record Jwk(String kty, String kid, String alg, String n, String e) {}
}

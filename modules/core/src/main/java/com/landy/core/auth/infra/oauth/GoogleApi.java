package com.landy.core.auth.infra.oauth;

import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

@HttpExchange(url = "https://oauth2.googleapis.com/tokeninfo")
public interface GoogleApi {

    @GetExchange
    GoogleTokenInfo fetchEmail(@RequestParam("id_token") String idToken);

    record GoogleTokenInfo(String aud, String email) {}
}

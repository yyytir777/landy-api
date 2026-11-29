package com.landy.apis.bootstrap.support;

import static org.mockito.Mockito.mock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;

/** API의 실행 조립 검증에서 외부 자격증명 없이 Firebase SDK 빈을 등록한다. */
@Configuration(proxyBeanMethods = false)
@Profile("test")
public class FirebaseTestConfiguration {

    @Bean
    FirebaseApp firebaseApp() {
        return mock(FirebaseApp.class);
    }

    @Bean
    FirebaseMessaging firebaseMessaging() {
        return mock(FirebaseMessaging.class);
    }
}

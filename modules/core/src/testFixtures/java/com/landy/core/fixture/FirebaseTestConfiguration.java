package com.landy.core.fixture;

import static org.mockito.Mockito.mock;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;

/** 실제 DB·트랜잭션 테스트에서도 외부 Firebase 자격증명과 네트워크를 사용하지 않는다. */
@TestConfiguration(proxyBeanMethods = false)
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

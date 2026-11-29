package com.landy.admin.fixture;

import static org.mockito.Mockito.mock;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import com.google.firebase.messaging.FirebaseMessaging;

import com.landy.admin.infra.fcm.AdminFirebaseConfig;

/**
 * 관리자 테스트 컨텍스트가 외부 Firebase 자격증명과 네트워크 없이 뜨게 하는 대역이다.
 *
 * <p>운영 관리자 Firebase 설정은 테스트 프로필에서 빠지므로, 관리자 FCM 발송·토픽 관리가 쓰는 메시징을 운영과 같은 이름으로 기본 후보에서
 * 빼고 등록한다. 관리자 진입점은 관리자·contract-ocr 패키지만 스캔하므로 기본 후보 {@link FirebaseMessaging}을 요구하는 빈은 없다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class AdminFirebaseTestConfiguration {

    @Bean(name = AdminFirebaseConfig.ADMIN_FIREBASE_MESSAGING, defaultCandidate = false)
    FirebaseMessaging adminFirebaseMessaging() {
        return mock(FirebaseMessaging.class);
    }
}

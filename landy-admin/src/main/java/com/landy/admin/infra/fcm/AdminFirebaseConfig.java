package com.landy.admin.infra.fcm;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;

/**
 * 관리자 FCM 발송·토픽 관리가 쓰는 Firebase 연결이다. 사용자 경로와 같은 서비스 계정 키({@code firebase.service-account-path})와
 * 같은 연결·읽기 timeout을 쓰되 이름 있는 앱({@value #APP_NAME})으로 따로 만든다.
 *
 * <p>통합 실행에서는 사용자 경로의 Firebase 설정과 한 컨텍스트에 있다. 그쪽은 기본 앱을 타입으로 주입받으므로 관리자 빈은 기본
 * 후보에서 빼고 {@code @Qualifier(ADMIN_FIREBASE_MESSAGING)}로만 주입한다. 또 그쪽은 "등록된 앱이 하나라도 있으면 기본 앱을
 * 꺼내 쓴다"고 판정하므로 이름 있는 앱이 먼저 생기면 기본 앱 생성이 실패한다. 그래서 관리자 앱은 지연 생성하고, 모든 일반 싱글턴이
 * 만들어진 뒤에 한 번 미리 만들어 키 파일 오류는 기동 시점에 드러나게 한다.
 *
 * <p>테스트 프로필에서는 외부 자격증명 없이 기동하도록 만들지 않는다. 관리자 FCM을 부르는 테스트는 클라이언트를 대체한다.
 */
@Configuration(proxyBeanMethods = false)
@Profile("!test")
public class AdminFirebaseConfig {

    public static final String ADMIN_FIREBASE_MESSAGING = "adminFirebaseMessaging";

    static final String APP_NAME = "landy-admin";

    private static final int CONNECT_TIMEOUT_MILLIS = 5_000; // 5초
    private static final int READ_TIMEOUT_MILLIS = 15_000; // 15초

    @Lazy
    @Bean(name = ADMIN_FIREBASE_MESSAGING, defaultCandidate = false)
    FirebaseMessaging adminFirebaseMessaging(@Value("${firebase.service-account-path}") Resource serviceAccount) {
        return FirebaseMessaging.getInstance(adminFirebaseApp(serviceAccount));
    }

    /** 사용자 경로의 기본 앱이 먼저 만들어진 뒤에 관리자 앱을 만들어 기동 순서와 무관하게 두 앱이 함께 뜨게 한다. */
    @Bean
    SmartInitializingSingleton adminFirebaseMessagingInitializer(
            @Qualifier(ADMIN_FIREBASE_MESSAGING) ObjectProvider<FirebaseMessaging> adminFirebaseMessaging) {
        return adminFirebaseMessaging::getObject;
    }

    /** 같은 JVM에서 이미 만든 관리자 앱이 있으면 재사용한다. 테스트 컨텍스트 재생성·재시작에서 같은 이름의 중복 등록을 막는다. */
    static FirebaseApp adminFirebaseApp(Resource serviceAccount) {
        for (FirebaseApp app : FirebaseApp.getApps()) {
            if (APP_NAME.equals(app.getName())) {
                return app;
            }
        }
        try (InputStream stream = serviceAccount.getInputStream()) {
            GoogleCredentials credentials = GoogleCredentials.fromStream(stream);
            FirebaseOptions options = FirebaseOptions.builder()
                    .setCredentials(credentials)
                    .setConnectTimeout(CONNECT_TIMEOUT_MILLIS)
                    .setReadTimeout(READ_TIMEOUT_MILLIS)
                    .build();
            return FirebaseApp.initializeApp(options, APP_NAME);
        } catch (IOException exception) {
            throw new UncheckedIOException("관리자 Firebase 서비스 계정 키를 읽을 수 없습니다.", exception);
        }
    }
}

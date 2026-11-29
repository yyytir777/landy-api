package com.landy.admin.infra.fcm;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;

import com.landy.core.notification.infra.fcm.FirebaseConfig;

/**
 * 통합 실행에서 사용자 경로의 Firebase 설정과 관리자 Firebase 설정이 등록 순서와 무관하게 함께 뜨는지 확인한다.
 *
 * <p>사용자 경로 설정은 "등록된 앱이 있으면 기본 앱을 꺼낸다"고 판정하므로 관리자 이름 있는 앱이 먼저 생기면 기본 앱 생성이
 * 실패한다. 관리자 앱은 일반 싱글턴이 모두 만들어진 뒤에 생기므로 어느 순서로 등록해도 기본 앱이 먼저 생겨야 한다. 타입으로
 * 주입받는 사용자 경로의 FirebaseMessaging은 계속 기본 앱이어야 한다.
 */
class AdminFirebaseConfigCoreContractTest {

    @TempDir
    private Path workDirectory;

    @AfterEach
    void deleteApps() {
        FirebaseApp.getApps().forEach(FirebaseApp::delete);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void bothAppsStartRegardlessOfConfigurationOrder(boolean adminFirst) throws Exception {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withPropertyValues(
                        "firebase.service-account-path=" + serviceAccount().toUri());
        runner = adminFirst
                ? runner.withUserConfiguration(AdminFirebaseConfig.class, FirebaseConfig.class)
                : runner.withUserConfiguration(FirebaseConfig.class, AdminFirebaseConfig.class);

        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(FirebaseApp.getApps())
                    .extracting(FirebaseApp::getName)
                    .containsExactlyInAnyOrder(FirebaseApp.DEFAULT_APP_NAME, AdminFirebaseConfig.APP_NAME);
            // 사용자 경로는 타입으로 기본 앱의 발송 클라이언트만 받는다.
            assertThat(context.getBean(FirebaseMessaging.class))
                    .isSameAs(FirebaseMessaging.getInstance(FirebaseApp.getInstance()));
            assertThat(context.getBean(AdminFirebaseConfig.ADMIN_FIREBASE_MESSAGING, FirebaseMessaging.class))
                    .isSameAs(FirebaseMessaging.getInstance(FirebaseApp.getInstance(AdminFirebaseConfig.APP_NAME)));
        });
    }

    /** 외부 호출 없이 FirebaseApp을 초기화할 수 있는 일회용 서비스 계정 키를 만든다. */
    private Path serviceAccount() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String privateKey = Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        return Files.writeString(workDirectory.resolve("firebase-service-account.json"), """
            {"type": "service_account", "project_id": "landy-admin-test", "private_key_id": "test",
             "private_key": "-----BEGIN PRIVATE KEY-----\\n%s\\n-----END PRIVATE KEY-----\\n",
             "client_email": "test@landy-admin-test.iam.gserviceaccount.com", "client_id": "0"}
            """.formatted(privateKey));
    }
}

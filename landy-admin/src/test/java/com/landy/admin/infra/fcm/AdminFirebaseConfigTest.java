package com.landy.admin.infra.fcm;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;

/**
 * 관리자 Firebase 앱이 사용자 경로의 기본 앱과 섞이지 않게 만들어지는지 확인한다. 외부 호출 없이 초기화할 수 있는 일회용 서비스
 * 계정 키를 쓴다.
 */
class AdminFirebaseConfigTest {

    @TempDir
    private Path workDirectory;

    @AfterEach
    void deleteAdminApp() {
        FirebaseApp.getApps().stream()
                .filter(app -> AdminFirebaseConfig.APP_NAME.equals(app.getName()))
                .forEach(FirebaseApp::delete);
    }

    @Test
    void createsNamedAppOnceSingletonsAreReadyAndKeepsItOutOfTypeInjection() throws Exception {
        runner().withPropertyValues(
                        "firebase.service-account-path=" + serviceAccount().toUri())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AbstractBeanDefinition definition = (AbstractBeanDefinition)
                            context.getBeanFactory().getBeanDefinition(AdminFirebaseConfig.ADMIN_FIREBASE_MESSAGING);
                    // 사용자 경로의 FirebaseMessaging 타입 주입과 Boot 자동 구성에 끼어들지 않는다.
                    assertThat(definition.isDefaultCandidate()).isFalse();
                    assertThat(definition.isLazyInit()).isTrue();
                    // 기동이 끝나면 관리자 앱이 이미 만들어져 있고 기본 앱은 만들지 않는다.
                    assertThat(FirebaseApp.getApps())
                            .extracting(FirebaseApp::getName)
                            .contains(AdminFirebaseConfig.APP_NAME)
                            .doesNotContain(FirebaseApp.DEFAULT_APP_NAME);
                    FirebaseMessaging messaging =
                            context.getBean(AdminFirebaseConfig.ADMIN_FIREBASE_MESSAGING, FirebaseMessaging.class);
                    assertThat(messaging)
                            .isSameAs(FirebaseMessaging.getInstance(
                                    FirebaseApp.getInstance(AdminFirebaseConfig.APP_NAME)));
                });
    }

    @Test
    void reusesTheNamedAppWhenTheContextStartsAgainInTheSameJvm() throws Exception {
        Path key = serviceAccount();
        runner().withPropertyValues("firebase.service-account-path=" + key.toUri())
                .run(context -> assertThat(context).hasNotFailed());

        runner().withPropertyValues("firebase.service-account-path=" + key.toUri())
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void failsAtStartupWhenTheServiceAccountKeyIsMissing() {
        runner().withPropertyValues("firebase.service-account-path="
                        + workDirectory.resolve("missing.json").toUri())
                .run(context -> assertThat(context).hasFailed());
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(AdminFirebaseConfig.class);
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

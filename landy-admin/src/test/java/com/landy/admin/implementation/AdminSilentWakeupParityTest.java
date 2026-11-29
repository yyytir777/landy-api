package com.landy.admin.implementation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * 관리자 silent wakeup 점검 발송이 batch의 날짜별 발송과 같은 payload 어휘와 설정 키를 쓰는지 대조한다.
 *
 * <p>두 실행 모듈은 서로 의존하지 않으므로 payload 상수와 설정을 각자 갖는다. 앱은 두 경로를 구분하지 않고 같은 웨이크업으로
 * 처리하므로 값과 설정 키를 함께 바꿔야 한다. 실제 Android 메시지 값은 각 모듈의 FCM 클라이언트 테스트가 확인한다.
 */
class AdminSilentWakeupParityTest {

    private static final Path REPOSITORY_ROOT = Path.of(System.getProperty("landy.repoRoot"));
    private static final Path BATCH_SENDER = REPOSITORY_ROOT.resolve(
            "landy-batch/src/main/java/com/landy/batch/notification/implementation/device/SilentWakeupSender.java");
    private static final Path BATCH_FCM_CLIENT = REPOSITORY_ROOT.resolve(
            "landy-batch/src/main/java/com/landy/batch/notification/infra/batch/fcm/SilentWakeupFcmClient.java");
    private static final Path ADMIN_FCM_CLIENT =
            REPOSITORY_ROOT.resolve("landy-admin/src/main/java/com/landy/admin/infra/fcm/AdminFcmClient.java");

    private static final Pattern SILENT_WAKEUP_PROPERTY = Pattern.compile("\\$\\{(fcm\\.silent-wakeup\\.[a-z-]+)}");

    @Test
    void wakeupPayloadConstantsMatchScheduledBatchSender() throws IOException {
        String batchSender = Files.readString(BATCH_SENDER);

        assertThat(stringConstant(batchSender, "WAKEUP_TYPE")).isEqualTo(AdminFcmMessageSender.WAKEUP_TYPE);
        assertThat(stringConstant(batchSender, "WAKEUP_ID_PREFIX")).isEqualTo(AdminFcmMessageSender.WAKEUP_ID_PREFIX);
    }

    @Test
    void silentWakeupSettingsUseTheBatchConfigurationKeys() throws IOException {
        String batchClient = Files.readString(BATCH_FCM_CLIENT);
        String adminClient = Files.readString(ADMIN_FCM_CLIENT);

        assertThat(silentWakeupProperties(adminClient + Files.readString(adminSender())))
                .as("관리자와 batch가 읽는 silent wakeup 설정 키")
                .containsAll(silentWakeupProperties(batchClient + Files.readString(BATCH_SENDER)));
    }

    private static Path adminSender() {
        return REPOSITORY_ROOT.resolve(
                "landy-admin/src/main/java/com/landy/admin/implementation/AdminFcmMessageSender.java");
    }

    private static String stringConstant(String source, String name) {
        Matcher matcher = Pattern.compile("static final String " + name + " = \"([^\"]*)\";")
                .matcher(source);
        assertThat(matcher.find()).as("batch 상수 %s", name).isTrue();
        return matcher.group(1);
    }

    private static Set<String> silentWakeupProperties(String source) {
        Set<String> properties = new TreeSet<>();
        Matcher matcher = SILENT_WAKEUP_PROPERTY.matcher(source);
        while (matcher.find()) {
            properties.add(matcher.group(1));
        }
        return properties;
    }
}

package com.landy.core.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.convert.DurationStyle;
import org.yaml.snakeyaml.Yaml;

/**
 * 종료 중에도 진행 중인 {@code @Async} 알림톡 제출이 끊기지 않아야 한다.
 *
 * <p>끊기면 {@code markSubmitted}만 커밋된 {@code PENDING}이 남는데, 제출 여부를 모르는 상태의 재전송은
 * 이중 과금이라 서버가 스스로 풀 수 없다. 배포 게이트는 배치 발화 시각만 보므로, 임대인이 아무 때나 누르는
 * 이 경로는 지켜 주지 못한다.
 *
 * <p>테스트용 설정이나 실행 진입점 설정이 아니라 core가 소유한 공통 런타임 설정을 직접 읽는다.
 */
@DisplayName("@Async 종료 대기 설정")
class AsyncShutdownConfigTest {

    private static final Path RUNTIME_CONFIGURATION =
            Path.of(System.getProperty("landy.repoRoot"), "modules/core/src/main/resources/landy-runtime.yml");

    /** SolapiAlimtalkClient가 설정한 전체 HTTP callTimeout이다. */
    private static final Duration SOLAPI_CLIENT_TIMEOUT = Duration.ofSeconds(50);

    @Test
    @DisplayName("켜져 있고, 공급자 타임아웃보다 길게 기다린다")
    void awaitsLongerThanProviderTimeout() throws IOException {
        Map<String, Object> shutdown = shutdownSettings();

        assertThat(shutdown.get("await-termination"))
                .as("끄면 종료가 실행 중인 제출 스레드를 인터럽트해 PENDING을 남긴다")
                .isEqualTo(true);
        // 가장 느린 제출이 공급자 타임아웃 벽에 닿을 때까지 기다려야 결과 기록까지 끝난다.
        assertThat(DurationStyle.detectAndParse(String.valueOf(shutdown.get("await-termination-period"))))
                .isGreaterThan(SOLAPI_CLIENT_TIMEOUT);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> shutdownSettings() throws IOException {
        // 첫 문서가 프로파일과 무관한 공통 값이다. 뒤 문서는 prod에서만 켜진다.
        Map<String, Object> node = (Map<String, Object>) new Yaml()
                .loadAll(Files.readString(RUNTIME_CONFIGURATION))
                .iterator()
                .next();
        for (String key : List.of("spring", "task", "execution", "shutdown")) {
            node = (Map<String, Object>) node.get(key);
        }
        return node;
    }
}

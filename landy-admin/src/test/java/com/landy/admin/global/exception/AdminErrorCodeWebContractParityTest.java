package com.landy.admin.global.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * 관리자·계약서 OCR이 공용 오류에서 복제한 코드가 사용자 API의 같은 이름 오류와 같은 HTTP 계약을 내는지 대조한다.
 *
 * <p>관리자는 web을 참조하지 않게 되므로 의존 없이 web의 공용 오류 fixture 파일을 직접 읽는다. problem type은 상수 이름에서
 * 나오므로 이름이 같으면 status·title·type·detail도 같아야 한다. 관리자만 쓰는 코드는 공용 fixture에 없어야 하며, 철자가 틀린
 * 복제 코드가 관리자 전용 코드로 잘못 통과하지 않도록 그 목록을 여기서 명시한다.
 */
@DisplayName("관리자 오류 계약과 공용 오류 계약의 같은 이름 대조")
class AdminErrorCodeWebContractParityTest {

    private static final Path WEB_CONTRACT = Path.of(
            System.getProperty("landy.repoRoot"), "modules/web/src/test/resources/error-code-http-contract.tsv");

    private static final Set<String> ADMIN_OWNED_CODES = Set.of(
            "SUBSCRIPTION_GRANT_NOT_FOUND",
            "SUBSCRIPTION_GRANT_INVALID",
            "SUBSCRIPTION_ENVIRONMENT_NOT_ALLOWED",
            "SUBSCRIPTION_IDEMPOTENCY_CONFLICT",
            "ALIMTALK_TEMPLATE_NOT_FOUND",
            "ALIMTALK_TEMPLATE_VARIABLE_MISSING",
            "ALIMTALK_NOT_FOUND",
            "ALIMTALK_NOT_PENDING",
            "CONTRACT_OCR_CALLBACK_UNAUTHORIZED",
            "CONTRACT_OCR_MANUAL_COMPLETION_NOT_ALLOWED",
            "ADMIN_FORBIDDEN",
            "GEOCODING_UNAVAILABLE",
            "ADMIN_CANNOT_DELETE_SELF",
            "ADMIN_CANNOT_DEMOTE_SELF",
            "ADMIN_CANNOT_IMPERSONATE_ADMIN",
            "FCM_TOPIC_SUBSCRIPTION_FAILED",
            "FCM_TOKEN_NOT_FOUND",
            "OUTBOX_NOT_FOUND",
            "OUTBOX_NOT_REQUEUEABLE",
            "RELEASE_POLICY_NOT_FOUND",
            "RELEASE_POLICY_INVALID",
            "BATCH_EXECUTION_NOT_FOUND",
            "BATCH_SCHEDULE_NOT_FOUND",
            "BATCH_CRON_INVALID",
            "CONTRACT_OCR_ARTIFACT_INVALID",
            "CONTRACT_OCR_ANALYSIS_DISABLED",
            "CONTRACT_OCR_ANALYSIS_NOT_ALLOWED");

    @Test
    @DisplayName("관리자만 쓰는 코드는 공용 계약에 없고, 나머지는 모두 공용 계약에 같은 이름으로 있다")
    void everyRowIsEitherAdminOwnedOrMirroredFromTheSharedContract() throws IOException {
        Map<String, List<String>> shared = readWebContract();
        List<String> adminCodes =
                readAdminContract().stream().map(row -> row.get(1)).toList();

        assertThat(adminCodes).containsAll(ADMIN_OWNED_CODES);
        assertThat(adminCodes).filteredOn(ADMIN_OWNED_CODES::contains).noneMatch(shared::containsKey);
        assertThat(adminCodes)
                .filteredOn(code -> !ADMIN_OWNED_CODES.contains(code))
                .isNotEmpty()
                .allMatch(shared::containsKey);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mirroredRows")
    @DisplayName("복제한 코드의 status·title·type·detail이 공용 계약과 같다")
    void mirroredRowMatchesTheSharedRowOfTheSameName(String code, List<String> adminRow) throws IOException {
        List<String> sharedRow = readWebContract().get(code);

        assertThat(sharedRow).as("공용 계약에 같은 이름의 행이 있어야 한다").isNotNull();
        // 관리자 표의 첫 열은 소유 모듈이므로 그 뒤의 code·status·title·type·detail을 공용 표와 그대로 비교한다.
        assertThat(adminRow.subList(1, adminRow.size())).isEqualTo(sharedRow);
    }

    private static Stream<Arguments> mirroredRows() throws IOException {
        return readAdminContract().stream()
                .filter(row -> !ADMIN_OWNED_CODES.contains(row.get(1)))
                .map(row -> Arguments.of(row.get(1), row));
    }

    private static List<List<String>> readAdminContract() throws IOException {
        String contract = new String(
                Objects.requireNonNull(AdminErrorCodeWebContractParityTest.class.getResourceAsStream(
                                "/admin-error-code-http-contract.tsv"))
                        .readAllBytes(),
                StandardCharsets.UTF_8);
        List<String> lines = contract.lines().toList();
        assertThat(lines.getFirst()).isEqualTo("owner\tcode\tstatus\ttitle\ttype\tdetail");
        return lines.stream().skip(1).map(line -> List.of(line.split("\t", -1))).toList();
    }

    private static Map<String, List<String>> readWebContract() throws IOException {
        List<String> lines = Files.readAllLines(WEB_CONTRACT, StandardCharsets.UTF_8);
        assertThat(lines.getFirst()).isEqualTo("code\tstatus\ttitle\ttype\tdetail");
        Map<String, List<String>> rows = new LinkedHashMap<>();
        for (String line : lines.subList(1, lines.size())) {
            List<String> columns = List.of(line.split("\t", -1));
            assertThat(columns).hasSize(5);
            assertThat(rows.put(columns.getFirst(), columns))
                    .as("중복 행: %s", line)
                    .isNull();
        }
        return rows;
    }
}

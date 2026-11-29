package com.landy.admin.domain.type;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 관리자가 따로 가진 예약 키·Job 이름·Step 처리 형태가 배치 실행기와 어긋나지 않게 한다.
 *
 * <p>실행 모듈끼리 참조하지 않으므로 landy-batch가 실제 trigger·JobConfig와 대조하는 운영 계약 파일을 기준으로 삼는다.
 * 키가 어긋나면 어드민 목록에서 예약이 사라지거나 수정 요청이 404가 되고, Step 이름이 어긋나면 이력 화면이 실제 Step을
 * UNKNOWN으로 표시한다.
 */
@DisplayName("관리자 Batch 운영 메타데이터와 실행기 계약")
class AdminBatchOperationsContractTest {

    private static final Path CONTRACT = Path.of(
            System.getProperty("landy.repoRoot"), "landy-batch/src/test/resources/batch-operations-contract.tsv");

    @Test
    @DisplayName("예약 키와 키별 Job 이름이 실행기 계약과 같다")
    void scheduleKeysAndJobNamesMatchBatchContract() throws IOException {
        Map<String, String> adminJobNames = Arrays.stream(AdminBatchScheduleKey.values())
                .collect(Collectors.toMap(Enum::name, AdminBatchScheduleKey::getJobName));

        assertThat(adminJobNames).containsExactlyInAnyOrderEntriesOf(section("schedule"));
        assertThat(AdminBatchScheduleKey.values())
                .allSatisfy(key -> assertThat(key.getLabel()).isNotBlank());
    }

    @Test
    @DisplayName("Step 처리 형태 목록이 실행기 계약과 같다")
    void stepKindsMatchBatchContract() throws IOException {
        @SuppressWarnings("unchecked")
        Map<String, AdminBatchStepKind> adminKinds = (Map<String, AdminBatchStepKind>)
                ReflectionTestUtils.getField(AdminBatchStepKind.class, "KINDS_BY_STEP_NAME");
        Map<String, AdminBatchStepKind> contractKinds = section("step").entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> AdminBatchStepKind.valueOf(entry.getValue())));

        assertThat(adminKinds).containsExactlyInAnyOrderEntriesOf(contractKinds);
        contractKinds.forEach((stepName, kind) ->
                assertThat(AdminBatchStepKind.of(stepName)).as(stepName).isEqualTo(kind));
    }

    @Test
    @DisplayName("현재 정의에 없는 과거 Step 이름은 종류를 추측하지 않는다")
    void unknownLegacyStepKeepsUnknownKind() {
        assertThat(AdminBatchStepKind.of("removedStep")).isEqualTo(AdminBatchStepKind.UNKNOWN);
    }

    private Map<String, String> section(String section) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        for (String line : Files.readAllLines(CONTRACT)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] columns = line.split("\t", -1);
            assertThat(columns).as("계약 행은 구분·이름·값 세 칸이다: %s", line).hasSize(3);
            if (columns[0].equals(section)) {
                assertThat(values.put(columns[1], columns[2]))
                        .as("계약 이름 중복: %s", columns[1])
                        .isNull();
            }
        }
        assertThat(values).as("계약의 %s 구역이 비어 있으면 안 된다", section).isNotEmpty();
        return values;
    }
}

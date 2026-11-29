package com.landy.batch.global.infra.batch.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.scheduling.support.CronExpression;
import org.yaml.snakeyaml.Yaml;

import com.landy.batch.global.domain.batch.BatchScheduleKey;

/**
 * 배포 워크플로가 아는 발화 시각이 실제 스케줄과 같은지 확인한다.
 *
 * <p>워크플로는 "발화 직전"만 정적으로 막고 "지금 도는 중"은 앱에 물어본다. 앞쪽 판단의 근거가 YAML에 박힌 시각
 * 목록이라, cron 기본값을 옮기고 목록을 그대로 두면 게이트는 통과하는데 배포가 교체 중에 Job을 시작시킨다.
 */
@DisplayName("배포 게이트가 아는 배치 발화 시각")
class BatchDeployWindowTest {

    private static final Path WORKFLOW = Path.of(System.getProperty("landy.repoRoot"), ".github/workflows/deploy.yml");
    private static final Pattern FIRE_TIMES = Pattern.compile("BATCH_FIRE_TIMES_KST: \"([0-9 ]+)\"");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HHmm");

    /** 워크플로가 쓰는 가장 긴 여유다. 이보다 이른 발화가 생기면 창이 자정을 넘어가 계산이 깨진다. */
    private static final int LONGEST_LEAD_MINUTES = 20;

    /** 요일 조건이 있는 cron을 쓰게 되면 이 날짜 하나로는 부족해지므로, 그때 이 테스트도 함께 넓힌다. */
    private static final LocalDate ANY_DAY = LocalDate.of(2026, 9, 21);

    @TempDir
    Path temporaryDirectory;

    @Test
    @DisplayName("BatchScheduleKey의 기본 cron이 내는 시각과 정확히 같고 서로 겹치지 않는다")
    void matchesEveryFireTimeOfTheDefaultSchedules() throws IOException {
        List<String> scheduled = new ArrayList<>();
        for (BatchScheduleKey key : BatchScheduleKey.values()) {
            if (!key.requiresDeployPrediction()) continue;
            fireTimesOn(ANY_DAY, key).forEach(fireTime -> scheduled.add(fireTime.format(HHMM)));
        }

        assertThat(scheduled)
                .as("기본 발화 시각이 겹치면 worker 1개·대기열 0인 batch executor가 뒤 Job을 거절한다")
                .doesNotHaveDuplicates();
        assertThat(workflowFireTimes())
                .as("워크플로의 BATCH_FIRE_TIMES_KST를 BatchScheduleKey와 맞춰야 한다")
                .containsExactlyInAnyOrderElementsOf(scheduled);
    }

    @Test
    @DisplayName("자정 직후 발화가 없어 창 계산이 날짜를 넘지 않는다")
    void keepsEveryFireTimeAfterTheLongestLead() throws IOException {
        assertThat(workflowFireTimes())
                .allSatisfy(fireTime -> assertThat(LocalTime.parse(fireTime, HHMM))
                        .isAfterOrEqualTo(LocalTime.MIDNIGHT.plusMinutes(LONGEST_LEAD_MINUTES)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"02:50", "03:20", "03:50"})
    @DisplayName("기존 정리와 집수리 일일 Job의 발화 보호 창이 끝나면 실행 상태를 확인하고 배포를 허용한다")
    void checksAgainAfterTheFinalWaitClosesTheProtectedWindow(String initialTime) throws Exception {
        GateRun result = runDeploymentGate(LocalTime.parse(initialTime), false);

        assertThat(result.exitCode()).isZero();
        assertThat(result.waits()).isEqualTo(24);
        assertThat(result.requests()).isEqualTo(1);
        assertThat(result.elapsedSeconds()).isEqualTo(12 * 60);
    }

    @Test
    @DisplayName("계속 실행 중이면 마지막 확인 후 추가 대기 없이 실패한다")
    void stopsAfterTheBoundedWaitBudgetWhenJobsRemainRunning() throws Exception {
        GateRun result = runDeploymentGate(LocalTime.of(1, 0), true);

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.waits()).isEqualTo(24);
        assertThat(result.requests()).isEqualTo(25);
        assertThat(result.elapsedSeconds()).isEqualTo(12 * 60);
    }

    /** 실제 workflow body를 실행하되 시계·sleep·HTTP 명령만 바꿔 네트워크나 실제 대기를 만들지 않는다. */
    @SuppressWarnings("unchecked")
    private GateRun runDeploymentGate(LocalTime initialTime, boolean running) throws Exception {
        Map<String, Object> workflow = new Yaml().load(Files.readString(WORKFLOW));
        Map<String, Object> jobs = (Map<String, Object>) workflow.get("jobs");
        Map<String, Object> prod = (Map<String, Object>) jobs.get("deploy-prod");
        List<Map<String, Object>> steps = (List<Map<String, Object>>) prod.get("steps");
        String body = (String) steps.stream()
                .filter(step -> "Wait until no batch job runs or starts".equals(step.get("name")))
                .findFirst()
                .orElseThrow()
                .get("run");
        Path script = temporaryDirectory.resolve("gate.sh");
        Path elapsed = temporaryDirectory.resolve("elapsed");
        Path waits = temporaryDirectory.resolve("waits");
        Path requests = temporaryDirectory.resolve("requests");
        Files.writeString(elapsed, "0");
        Files.writeString(waits, "");
        Files.writeString(requests, "");
        Files.writeString(script, """
                date() {
                  local total=$(( INITIAL_SECONDS + $(cat "$GATE_ELAPSED") ))
                  printf '%02d%02d\n' "$(( total / 3600 ))" "$(( total / 60 % 60 ))"
                }
                sleep() {
                  printf '%s\n' "$1" >> "$GATE_WAITS"
                  printf '%s\n' "$(( $(cat "$GATE_ELAPSED") + $1 ))" > "$GATE_ELAPSED"
                }
                curl() {
                  printf 'request\n' >> "$GATE_REQUESTS"
                  printf '{"running":%s,"startingSoon":false}\n' "$MOCK_RUNNING"
                }
                jq() { cat >/dev/null; printf '%s\n' "$MOCK_RUNNING"; }
                """ + body);
        ProcessBuilder builder = new ProcessBuilder("bash", script.toString());
        builder.environment()
                .putAll(Map.of(
                        "INITIAL_SECONDS", Integer.toString(initialTime.toSecondOfDay()),
                        "GATE_ELAPSED", elapsed.toString(),
                        "GATE_WAITS", waits.toString(),
                        "GATE_REQUESTS", requests.toString(),
                        "MOCK_RUNNING", Boolean.toString(running),
                        "BATCH_FIRE_TIMES_KST", String.join(" ", workflowFireTimes()),
                        "LEAD_MINUTES", "10",
                        "TAIL_MINUTES", "2",
                        "PUBLIC_BASE_URL", "http://unused.test"));
        Path output = temporaryDirectory.resolve("output");
        Process process = builder.redirectErrorStream(true)
                .redirectOutput(output.toFile())
                .start();
        boolean finished = process.waitFor(10, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
        }
        assertThat(finished).as("배포 게이트 fixture가 끝나지 않았습니다").isTrue();
        return new GateRun(
                process.exitValue(),
                Files.readAllLines(waits).size(),
                Files.readAllLines(requests).size(),
                Integer.parseInt(Files.readString(elapsed).trim()));
    }

    private record GateRun(int exitCode, int waits, int requests, int elapsedSeconds) {}

    private List<String> workflowFireTimes() throws IOException {
        Matcher matcher = FIRE_TIMES.matcher(Files.readString(WORKFLOW));
        assertThat(matcher.find())
                .as("배포 워크플로에서 BATCH_FIRE_TIMES_KST를 찾지 못했습니다")
                .isTrue();
        return Arrays.asList(matcher.group(1).trim().split("\\s+"));
    }

    private static List<LocalDateTime> fireTimesOn(LocalDate date, BatchScheduleKey key) {
        CronExpression cron = CronExpression.parse(key.getDefaultCronExpression());
        List<LocalDateTime> fireTimes = new ArrayList<>();
        LocalDateTime next = cron.next(date.atStartOfDay().minusNanos(1));
        while (next != null && next.toLocalDate().equals(date)) {
            fireTimes.add(next);
            next = cron.next(next);
        }
        return fireTimes;
    }
}

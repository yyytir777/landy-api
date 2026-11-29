package com.landy.batch.global.infra.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code batch-operations-contract.tsv}를 읽는다. landy-admin도 같은 파일로 자기 예약 키·Job 이름·Step 처리 형태를
 * 대조하므로, 실행기 쪽 테스트는 실제 trigger·JobConfig가 이 파일과 같은지 확인한다.
 */
public final class BatchOperationsContract {

    private static final String RESOURCE = "/batch-operations-contract.tsv";

    private BatchOperationsContract() {}

    /** 예약 키 이름 → 그 키가 시작하는 Job 이름. */
    public static Map<String, String> scheduleJobNames() {
        return section("schedule");
    }

    /** Step 이름 → 처리 형태(CHUNK·TASKLET). */
    public static Map<String, String> stepKinds() {
        return section("step");
    }

    private static Map<String, String> section(String section) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String line : read().split("\n")) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] columns = line.split("\t", -1);
            assertThat(columns).as("계약 행은 구분·이름·값 세 칸이다: %s", line).hasSize(3);
            if (!columns[0].equals(section)) {
                continue;
            }
            assertThat(values.put(columns[1], columns[2]))
                    .as("계약 이름 중복: %s", columns[1])
                    .isNull();
        }
        assertThat(values).as("계약의 %s 구역이 비어 있으면 안 된다", section).isNotEmpty();
        return Collections.unmodifiableMap(values);
    }

    private static String read() {
        try (InputStream contract = BatchOperationsContract.class.getResourceAsStream(RESOURCE)) {
            assertThat(contract).as("배치 운영 계약 파일: %s", RESOURCE).isNotNull();
            return new String(contract.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}

package com.landy.admin.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;

/**
 * 관리자 발송 선점 쿼리의 상태 목록이 부분 인덱스 {@code ix_notification_outbox_dispatch_ready}의 조건과 같은지 마이그레이션
 * 원문으로 대조한다.
 *
 * <p>상태 목록이 인덱스 조건과 다르면 PostgreSQL이 부분 인덱스를 증명하지 못해 누적된 SENT·SKIPPED 이력까지 정렬한다. 같은
 * 대기열을 사용자 경로·배치의 발송기가 1분마다 선점하므로 관리자 쿼리만 느려져도 행 잠금 대기가 길어진다.
 */
class AdminNotificationOutboxDispatchIndexTest {

    private static final Path DISPATCH_INDEX_MIGRATION = Path.of(System.getProperty("landy.repoRoot"))
            .resolve(
                    "modules/core/src/main/resources/db/migration/V46__index_notification_generation_and_dispatch.sql");

    private static final Pattern INDEX_CONDITION =
            Pattern.compile("ix_notification_outbox_dispatch_ready.*?status IN \\(([^)]*)\\)", Pattern.DOTALL);
    private static final Pattern QUERY_STATUSES = Pattern.compile("outbox\\.status in \\((.*?)\\)", Pattern.DOTALL);

    @Test
    void claimQueryUsesTheSameLiteralStatusesAsThePartialIndex() throws Exception {
        assertThat(claimQueryStatuses()).containsExactlyElementsOf(indexStatuses());
    }

    private static List<String> indexStatuses() throws IOException {
        Matcher matcher = INDEX_CONDITION.matcher(Files.readString(DISPATCH_INDEX_MIGRATION));
        assertThat(matcher.find()).as("부분 인덱스 조건").isTrue();
        return Arrays.stream(matcher.group(1).split(","))
                .map(status -> status.trim().replace("'", ""))
                .toList();
    }

    private static List<String> claimQueryStatuses() throws NoSuchMethodException {
        String query = AdminNotificationOutboxRepository.class
                .getMethod("findAllReadyToDispatch", int.class, LocalDateTime.class, Pageable.class)
                .getAnnotation(Query.class)
                .value();
        Matcher matcher = QUERY_STATUSES.matcher(query);
        assertThat(matcher.find()).as("선점 쿼리의 상태 목록").isTrue();
        return Arrays.stream(matcher.group(1).split(","))
                .map(status ->
                        status.trim().replace("com.landy.admin.domain.type.AdminNotificationDeliveryStatus.", ""))
                .toList();
    }
}

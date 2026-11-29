package com.landy.core.user.domain.type;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

class UserDataRetentionSchemaContractTest {

    private static final Path MIGRATION_DIRECTORY =
            Path.of(System.getProperty("landy.repoRoot"), "modules/core/src/main/resources/db/migration");

    private static final Pattern CREATE_TABLE = Pattern.compile(
            "CREATE\\s+TABLE(?:\\s+IF\\s+NOT\\s+EXISTS)?\\s+([a-z0-9_]+)\\s*\\((.*?)\\);",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern OWNER_ID_COLUMN =
            Pattern.compile("\\b(?:user_id|account_id)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RENAME_TABLE =
            Pattern.compile("ALTER\\s+TABLE\\s+([a-z0-9_]+)\\s+RENAME\\s+TO\\s+([a-z0-9_]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DROP_TABLE =
            Pattern.compile("DROP\\s+TABLE(?:\\s+IF\\s+EXISTS)?\\s+([a-z0-9_]+)", Pattern.CASE_INSENSITIVE);

    @Test
    void everyDirectlyOwnedTableHasAnExplicitDeletionPolicy() throws IOException {
        Set<String> schemaTables = new HashSet<>();
        Set<String> droppedTables = new HashSet<>();
        Map<String, String> renamedTables = new java.util.HashMap<>();
        try (Stream<Path> migrations = Files.list(MIGRATION_DIRECTORY)) {
            for (Path migration :
                    migrations.filter(path -> path.toString().endsWith(".sql")).toList()) {
                String sql = Files.readString(migration);
                Matcher matcher = CREATE_TABLE.matcher(sql);
                while (matcher.find()) {
                    if (OWNER_ID_COLUMN.matcher(matcher.group(2)).find()) {
                        schemaTables.add(matcher.group(1).toLowerCase());
                    }
                }
                Matcher renameMatcher = RENAME_TABLE.matcher(sql);
                while (renameMatcher.find()) {
                    renamedTables.put(
                            renameMatcher.group(1).toLowerCase(),
                            renameMatcher.group(2).toLowerCase());
                }
                Matcher dropMatcher = DROP_TABLE.matcher(sql);
                while (dropMatcher.find()) {
                    droppedTables.add(dropMatcher.group(1).toLowerCase());
                }
            }
        }
        // 이후 마이그레이션에서 폐기된 테이블은 탈퇴 정책 대상이 아니다 (drop은 rename 이후 최종 이름 기준).
        schemaTables = schemaTables.stream()
                .map(table -> renamedTables.getOrDefault(table, table))
                .filter(table -> !droppedTables.contains(table))
                .collect(java.util.stream.Collectors.toSet());

        assertThat(UserDataRetentionPolicy.directlyOwnedTables()).isEqualTo(schemaTables);
    }
}

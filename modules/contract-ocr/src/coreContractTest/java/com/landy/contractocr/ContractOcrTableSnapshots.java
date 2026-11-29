package com.landy.contractocr;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 같은 시작 데이터에서 core와 contract-ocr가 남긴 행을 비교하려고 테이블을 PK 없이 읽는다.
 *
 * <p>PK는 시퀀스 값이라 실행마다 달라지므로 빼고, 나머지 컬럼은 JDBC가 읽은 값 그대로 비교한다. 정렬 기준은 행을 결정적으로
 * 구분하는 업무 키여야 한다.
 */
final class ContractOcrTableSnapshots {

    private ContractOcrTableSnapshots() {}

    static List<Map<String, Object>> rows(JdbcTemplate jdbc, String table, String orderBy) {
        return jdbc.queryForList("select * from " + table + " order by " + orderBy).stream()
                .map(ContractOcrTableSnapshots::withoutPrimaryKey)
                .toList();
    }

    private static Map<String, Object> withoutPrimaryKey(Map<String, Object> row) {
        Map<String, Object> values = new LinkedHashMap<>(row);
        // contract_ocr_* 테이블의 PK는 모두 contract_ocr_<이름>_id 형식이다. 업무 식별자(*_public_id 등)는 남긴다.
        values.keySet().removeIf(column -> column.startsWith("contract_ocr_") && column.endsWith("_id"));
        return values;
    }
}

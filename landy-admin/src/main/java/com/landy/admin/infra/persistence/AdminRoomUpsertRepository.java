package com.landy.admin.infra.persistence;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

/** 활성 호실 이름 유니크 인덱스를 충돌 키로 사용해 관리자 경로의 호실 생성을 사용자 경로와 같은 방식으로 멱등 처리한다. */
@Repository
@RequiredArgsConstructor
public class AdminRoomUpsertRepository {

    private final JdbcClient jdbcClient;

    /**
     * 활성 호실이 없을 때만 생성한다. 같은 건물·이름의 동시 요청은 PostgreSQL이 직렬화하며, 나중 요청은 unique 위반 대신 0을
     * 반환한다.
     *
     * <p>native SQL은 엔티티 감사 리스너를 거치지 않는다. 사용자 경로와 같은 행이 되도록 감사 컬럼을 DB 시각으로 직접 채운다.
     */
    public boolean insertActiveIfAbsent(Long userId, Long propertyId, String name) {
        int inserted = jdbcClient
                .sql("""
                        INSERT INTO rooms (
                            user_id, property_id, name, created_at, updated_at, deleted_at
                        )
                        VALUES (
                            :userId, :propertyId, :name, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, NULL
                        )
                        ON CONFLICT (property_id, name) WHERE deleted_at IS NULL
                        DO NOTHING
                        """)
                .param("userId", userId)
                .param("propertyId", propertyId)
                .param("name", name)
                .update();

        return inserted == 1;
    }
}

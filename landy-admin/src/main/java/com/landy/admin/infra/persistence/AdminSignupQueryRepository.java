package com.landy.admin.infra.persistence;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import javax.sql.DataSource;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.landy.admin.application.readmodel.AdminSignupDailyCount;

/** 탈퇴·가입 상태·현재 역할에 관계없이 users 최초 생성일의 가입 건수를 읽는다. */
@Repository
public class AdminSignupQueryRepository {

    private final JdbcClient jdbcClient;

    public AdminSignupQueryRepository(DataSource dataSource) {
        this.jdbcClient = JdbcClient.create(dataSource);
    }

    /** 서울 벽시계로 저장된 created_at을 변환하지 않고 반열린 범위에서 날짜별로 한 번 집계한다. */
    public List<AdminSignupDailyCount> findDailyCounts(LocalDateTime startInclusive, LocalDateTime endExclusive) {
        return jdbcClient
                .sql("""
                        SELECT CAST(created_at AS date) AS signup_date, COUNT(*) AS signup_count
                        FROM users
                        WHERE created_at >= :startInclusive AND created_at < :endExclusive
                        GROUP BY CAST(created_at AS date)
                        ORDER BY signup_date ASC
                        """)
                .param("startInclusive", startInclusive)
                .param("endExclusive", endExclusive)
                .query((rows, rowNumber) -> new AdminSignupDailyCount(
                        rows.getObject("signup_date", LocalDate.class), rows.getLong("signup_count")))
                .list();
    }
}

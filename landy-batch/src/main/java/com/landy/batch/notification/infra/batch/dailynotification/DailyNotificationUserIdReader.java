package com.landy.batch.notification.infra.batch.dailynotification;

import jakarta.persistence.EntityManagerFactory;

import org.springframework.batch.infrastructure.item.database.JpaPagingItemReader;

/** 알림 설정이 켜져 있고 알림 대상 임차인이 남아 있는 사용자 ID만 페이지 단위로 읽는다. */
public class DailyNotificationUserIdReader extends JpaPagingItemReader<Long> {

    public static final String DAILY_NOTIFICATION_USER_ID_READER_NAME = "dailyNotificationUserIdReader";

    private static final String CANDIDATE_USER_ID_QUERY = """
            select candidate.userId
            from User candidate
            where candidate.deletedAt is null
              and (
                candidate.notifyDue = true
                or candidate.notifyOverdue = true
                or candidate.notifyContractExpiry = true
                or candidate.notifyContractStart = true
              )
              and (
                exists (
                  select tenant.tenantId
                  from Tenant tenant
                  where tenant.userId = candidate.userId
                    and tenant.deletedAt is null
                    and tenant.notifyEnabled = true
                )
              )
            order by candidate.userId asc
            """;

    public DailyNotificationUserIdReader(EntityManagerFactory entityManagerFactory, int pageSize) {
        super(entityManagerFactory);
        if (pageSize <= 0) {
            throw new IllegalArgumentException("notification.schedule.user-page-size는 양수여야 합니다.");
        }
        setName(DAILY_NOTIFICATION_USER_ID_READER_NAME);
        setQueryString(CANDIDATE_USER_ID_QUERY);
        setPageSize(pageSize);
        // Step이 항상 대상 전체를 다시 훑으므로 재시작 지점을 저장하지 않는다.
        setSaveState(false);
    }
}

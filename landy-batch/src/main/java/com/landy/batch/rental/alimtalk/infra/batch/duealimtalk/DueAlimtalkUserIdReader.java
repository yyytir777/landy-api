package com.landy.batch.rental.alimtalk.infra.batch.duealimtalk;

import jakarta.persistence.EntityManagerFactory;

import org.springframework.batch.infrastructure.item.database.JpaPagingItemReader;

/**
 * 설정을 켠 세입자를 가진 임대인만 읽는다.
 *
 * <p>계정 단위 차단 스위치({@code users.alimtalk_enabled})는 조건에 넣는다. 임대인의 푸시 수신 설정
 * ({@code users.notify_*})은 넣지 않는다. 그 설정은 임대인이 푸시를 받을지이고,
 * 이 Job은 세입자에게 보내는 별개의 채널이다. 금액 조건도 넣지 않는다. 회차 청구액 판정은 발송 직전에 한다.
 */
public class DueAlimtalkUserIdReader extends JpaPagingItemReader<Long> {

    public static final String DUE_ALIMTALK_USER_ID_READER_NAME = "dueAlimtalkUserIdReader";

    private static final String DUE_ALIMTALK_USER_ID_QUERY = """
            select candidate.userId
            from User candidate
            where candidate.deletedAt is null
              and candidate.alimtalkEnabled = true
              and exists (
                select tenant.tenantId
                from Tenant tenant
                where tenant.userId = candidate.userId
                  and tenant.deletedAt is null
                  and tenant.dueAlimtalkEnabled = true
              )
            order by candidate.userId asc
            """;

    public DueAlimtalkUserIdReader(EntityManagerFactory entityManagerFactory, int userPageSize) {
        super(entityManagerFactory);
        if (userPageSize <= 0) {
            throw new IllegalArgumentException("alimtalk.schedule.user-page-size는 양수여야 합니다.");
        }
        setName(DUE_ALIMTALK_USER_ID_READER_NAME);
        setQueryString(DUE_ALIMTALK_USER_ID_QUERY);
        setPageSize(userPageSize);
        // Step이 항상 대상 전체를 다시 훑으므로 재시작 지점을 저장하지 않는다.
        setSaveState(false);
    }
}

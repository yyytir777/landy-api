package com.landy.core.notification.infra.persistence;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.notification.domain.entity.FcmToken;

@Repository
public interface FcmTokenRepository extends JpaRepository<FcmToken, Long> {

    /**
     * value(FCM 토큰 값)의 unique 제약을 충돌 키로 삼아 토큰 등록을 멱등 처리한다.
     * race condition을 DB 레벨에서 차단하고, 충돌 시 user_id 및 platform 을 갱신하면서 deleted_at 을 비운다.
     * native 쿼리라 JPA Auditing 이 동작하지 않으므로 created_at/updated_at 을 직접 채워줘야 한다.
     */
    @Modifying
    @Query(value = """
            INSERT INTO fcm_tokens (
                user_id, value, platform, silent_wakeup_subscribed, created_at, updated_at, deleted_at
            )
            VALUES (:userId, :value, :platform, FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, NULL)
            ON CONFLICT (value) DO UPDATE SET
                user_id = EXCLUDED.user_id,
                platform = EXCLUDED.platform,
                silent_wakeup_subscribed = FALSE,
                updated_at = CURRENT_TIMESTAMP,
                deleted_at = NULL
            """, nativeQuery = true)
    void upsertByValue(@Param("userId") Long userId, @Param("value") String value, @Param("platform") String platform);

    /**
     * 트랜잭션 없는 비동기 리스너(SilentWakeupSubscriptionListener)에서 호출되므로 자체 트랜잭션이 필요하다.
     * 반환값은 갱신된 row 수다. 0이면 구독 처리 중 토큰이 삭제·비활성화된 것이다.
     */
    @Transactional
    @Modifying
    @Query(value = """
            UPDATE fcm_tokens
            SET silent_wakeup_subscribed = TRUE,
                updated_at = CURRENT_TIMESTAMP
            WHERE value = :value
                AND deleted_at IS NULL
            """, nativeQuery = true)
    int markSilentWakeupSubscribedByValue(@Param("value") String value);

    boolean existsByValueAndDeletedAtIsNull(String value);

    List<FcmToken> findAllByUserId(Long userId);

    List<FcmToken> findAllByUserIdAndDeletedAtIsNull(Long userId);

    boolean existsByFcmTokenIdAndUserIdAndValueAndDeletedAtIsNull(Long fcmTokenId, Long userId, String value);

    void deleteAllByUserId(Long userId);

    /**
     * FCM이 무효로 판정한 토큰을 값 기준으로 지운다. 지우지 않으면 발송할 때마다 같은 토큰이
     * 다시 대상에 들어가 UNREGISTERED 실패가 반복된다. 이미 폐기된 토큰이라 silent wakeup
     * 구독 해제는 호출하지 않는다. 해제 요청도 같은 이유로 실패한다.
     */
    @Modifying
    @Query("DELETE FROM FcmToken f WHERE f.value IN :values")
    int deleteAllByValueIn(@Param("values") Collection<String> values);
}

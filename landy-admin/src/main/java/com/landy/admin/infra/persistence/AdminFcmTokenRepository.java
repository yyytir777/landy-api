package com.landy.admin.infra.persistence;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminFcmToken;

/**
 * 관리자 알림 적재·발송과 silent wakeup 구독 정리가 쓰는 fcm_tokens 쿼리다. 운영자 화면의 목록·단건 조회는
 * {@link AdminFcmTokenQueryRepository}가 맡는다.
 *
 * <p>활성 판정({@code deleted_at IS NULL})과 무효 토큰의 값 기준 물리 삭제는 사용자 경로의 발송과 같은 규칙이다. 발송할 때마다
 * 같은 무효 토큰이 다시 대상에 들어가지 않게 지우는 것이므로 한쪽만 바꾸지 않는다.
 */
public interface AdminFcmTokenRepository extends Repository<AdminFcmToken, Long> {

    /** 알림 소유자의 활성 기기마다 발송 예약을 만들 때 쓴다. 정렬은 하지 않는다. */
    List<AdminFcmToken> findAllByUserIdAndDeletedAtIsNull(Long userId);

    /** 선점한 outbox의 토큰이 지금도 같은 사용자·값으로 활성 등록돼 있는지 확인한다. */
    boolean existsByFcmTokenIdAndUserIdAndValueAndDeletedAtIsNull(Long fcmTokenId, Long userId, String value);

    /** 비활성화 뒤 같은 값이 다시 등록됐는지 확인한다. 재등록됐으면 그 기기의 새 구독을 유지해야 한다. */
    boolean existsByValueAndDeletedAtIsNull(String value);

    /**
     * FCM이 무효로 판정한 토큰을 값 기준으로 지운다. 지우지 않으면 발송할 때마다 같은 토큰이 다시 대상에 들어가 같은 실패가
     * 반복된다. 이미 폐기된 토큰이라 silent wakeup 구독 해제는 호출하지 않는다. 해제 요청도 같은 이유로 실패한다.
     */
    @Modifying
    @Query("DELETE FROM AdminFcmToken f WHERE f.value IN :values")
    int deleteAllByValueIn(@Param("values") Collection<String> values);
}

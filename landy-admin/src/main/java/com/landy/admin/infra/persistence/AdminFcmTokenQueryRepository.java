package com.landy.admin.infra.persistence;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminFcmToken;

/**
 * 사용자별 FCM 토큰 목록과 운영자가 지정한 토큰 단건의 관리자 조회다.
 * 구독 표시·soft delete는 조회한 {@link AdminFcmToken}의 변경 감지로 바뀐 컬럼만 쓴다.
 */
public interface AdminFcmTokenQueryRepository extends Repository<AdminFcmToken, Long> {

    Page<AdminFcmToken> findAllByUserIdAndDeletedAtIsNull(Long userId, Pageable pageable);

    /** 잔존 토큰이 있어도 탈퇴 소유자의 외부 발송·구독 변경·비활성화를 허용하지 않는다. */
    @Query("""
            select t from AdminFcmToken t
            where t.fcmTokenId = :fcmTokenId and t.deletedAt is null
              and exists (select u.userId from AdminUserAccount u where u.userId = t.userId and u.deletedAt is null)
            """)
    Optional<AdminFcmToken> findByFcmTokenIdAndDeletedAtIsNull(@Param("fcmTokenId") Long fcmTokenId);
}

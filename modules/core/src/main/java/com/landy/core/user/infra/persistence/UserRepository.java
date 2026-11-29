package com.landy.core.user.infra.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.user.domain.entity.User;
import com.landy.core.user.domain.type.OAuthProvider;
import com.landy.core.user.domain.type.UserStatus;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUserIdAndDeletedAtIsNull(Long userId);

    /** 구독 이전·늦은 사건 식별을 위해 탈퇴한 계정의 UUID도 조회한다. */
    Optional<User> findByUserUuid(UUID userUuid);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.userId = :userId and u.deletedAt is null")
    Optional<User> findActiveByUserIdForUpdate(@Param("userId") Long userId);

    /** refresh 회전은 삭제된 사용자도 같은 user 행에서 직렬화한 뒤 기존 오류 계약을 결정한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.userId = :userId")
    Optional<User> findByUserIdForUpdate(@Param("userId") Long userId);

    Optional<User> findByProviderAndEmailAndDeletedAtIsNull(OAuthProvider provider, String email);

    /** 가입 중 전화번호 변경을 인증 완료와 같은 user 행 잠금으로 직렬화한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select u from User u
            where u.provider = :provider and u.email = :email and u.deletedAt is null
            """)
    Optional<User> findActiveByProviderAndEmailForUpdate(
            @Param("provider") OAuthProvider provider, @Param("email") String email);

    /** 가입 중인 DRAFT 사용자는 제외하고, 인증을 마친 활성 사용자의 전화번호 중복을 확인한다. */
    boolean existsByPhoneAndUserStatusNotAndDeletedAtIsNull(String phone, UserStatus userStatus);

    /**
     * 같은 번호로 다시 가입한 계정이 이전 계정의 무료 횟수를 이어받도록, 번호 인증을 마쳤던 탈퇴 계정을 최근 탈퇴 순으로 찾는다.
     *
     * <p>{@code withdrawnSince}보다 먼저 탈퇴한 계정은 처리방침의 번호 보유 기간이 지난 것이므로 수동 파기 전이라도 쓰지 않는다.
     */
    @Query("""
            select u.userId from User u
            where u.phone = :phone and u.deletedAt is not null and u.deletedAt >= :withdrawnSince
              and u.userId <> :userId
              and u.userStatus <> com.landy.core.user.domain.type.UserStatus.DRAFT
            order by u.deletedAt desc, u.userId desc
            """)
    List<Long> findWithdrawnUserIdsByPhone(
            @Param("phone") String phone,
            @Param("userId") Long userId,
            @Param("withdrawnSince") java.time.LocalDateTime withdrawnSince);
}

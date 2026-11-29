package com.landy.admin.infra.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminUserAccount;
import com.landy.admin.domain.type.AdminOAuthProvider;
import com.landy.admin.domain.type.AdminUserStatus;
import com.landy.admin.domain.type.UserRole;

/** 관리자 화면의 사용자 조회와 역할·설정·탈퇴 표시다. 사용자 행 생성은 사용자 경로가 담당한다. */
public interface AdminUserAccountRepository extends Repository<AdminUserAccount, Long> {

    /** 읽기 전용 계정 상세는 탈퇴 여부와 무관하게 현재 보존된 행을 조회한다. */
    Optional<AdminUserAccount> findByUserId(Long userId);

    Optional<AdminUserAccount> findByUserIdAndDeletedAtIsNull(Long userId);

    boolean existsByUserIdAndDeletedAtIsNull(Long userId);

    /**
     * 삭제되지 않은 사용자 행을 잠근다. 사용자 경로의 토큰 발급·회전·로그아웃·탈퇴가 모두 이 행을 먼저 잠그므로, 관리자 대리 로그인과
     * 대행 탈퇴도 같은 user → 하위 행 순서로 직렬화한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AdminUserAccount u where u.userId = :userId and u.deletedAt is null")
    Optional<AdminUserAccount> lockActive(@Param("userId") Long userId);

    /** 탈퇴 뒤 미확정 사용량도 같은 사용자 행으로 직렬화해 운영 정산한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from AdminUserAccount u where u.userId = :userId")
    Optional<AdminUserAccount> lockIncludingDeleted(@Param("userId") Long userId);

    /** 관리자 인증 요청마다 엔티티를 적재하지 않고 삭제되지 않은 사용자의 가입 상태와 현재 역할만 읽는다. */
    @Query("""
            select u.userStatus as userStatus, u.role as role from AdminUserAccount u
            where u.userId = :userId and u.deletedAt is null
            """)
    Optional<ActiveAccess> findActiveAccess(@Param("userId") Long userId);

    /** 목록에서만 탈퇴 행 포함 범위를 선택하고, 원본 이메일·전화번호·정확 ID와 기존 가입 조건으로 검색한다. */
    @Query("""
            select u from AdminUserAccount u
            where (:withdrawn is null
                   or (:withdrawn = false and u.deletedAt is null)
                   or (:withdrawn = true and u.deletedAt is not null))
              and (:userId is null or u.userId = :userId)
              and (:provider is null or u.provider = :provider)
              and (:status is null or u.userStatus = :status)
              and (:role is null or u.role = :role)
              and (cast(:textPattern as string) is null
                   or lower(u.email) like :textPattern escape '!'
                   or (:keywordId is not null and u.userId = :keywordId)
                   or (cast(:phonePattern as string) is not null and
                       replace(replace(replace(replace(replace(u.phone, '-', ''), ' ', ''), '(', ''), ')', ''), '+', '')
                       like :phonePattern escape '!'))
            """)
    Page<AdminUserAccount> findAllBySearchFilter(
            @Param("userId") Long userId,
            @Param("textPattern") String textPattern,
            @Param("phonePattern") String phonePattern,
            @Param("keywordId") Long keywordId,
            @Param("provider") AdminOAuthProvider provider,
            @Param("status") AdminUserStatus status,
            @Param("role") UserRole role,
            @Param("withdrawn") Boolean withdrawn,
            Pageable pageable);

    /** 건물 목록의 소유자 표시에 필요한 ID와 이메일만 조회하며 삭제된 사용자는 제외한다. */
    @Query("""
            select u.userId as userId, u.email as email from AdminUserAccount u
            where u.userId in :userIds and u.deletedAt is null
            """)
    List<UserEmail> findEmailsByUserIdIn(@Param("userIds") List<Long> userIds);

    /**
     * 삭제되지 않은 사용자의 역할이 실제로 바뀔 때만 role과 updated_at을 고친다. 다른 컬럼은 건드리지 않아 같은 행의 사용자 경로 변경을
     * 덮어쓰지 않고, 같은 역할 요청은 기존 dirty checking처럼 갱신 시각을 바꾸지 않는다. 호출자 트랜잭션 안에서 실행한다.
     */
    @Modifying
    @Query("""
            update AdminUserAccount u
            set u.role = :role, u.updatedAt = :updatedAt
            where u.userId = :userId and u.deletedAt is null and u.role <> :role
            """)
    int updateRole(
            @Param("userId") Long userId, @Param("role") UserRole role, @Param("updatedAt") LocalDateTime updatedAt);

    /** 관리자 인증 판정에 필요한 사용자 상태다. */
    interface ActiveAccess {

        /** 전화번호 인증 전(DRAFT)인지 판정한다. */
        AdminUserStatus getUserStatus();

        /** 관리자 권한을 판정한다. */
        UserRole getRole();
    }

    /** 관리자 목록의 소유자 이메일 조회 결과다. 사용자 엔티티 전체를 노출하지 않는다. */
    interface UserEmail {

        /** 이메일을 소유자 ID에 연결한다. */
        Long getUserId();

        /** 목록에 표시할 소유자의 이메일을 반환한다. */
        String getEmail();
    }
}

package com.landy.admin.infra.persistence;

import java.util.Optional;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminAppleCredential;

/** 관리자 대행 탈퇴의 Apple 토큰 철회 대상 조회와 credential 물리 삭제다. 생성·재연결은 사용자 경로가 담당한다. */
public interface AdminAppleCredentialRepository extends Repository<AdminAppleCredential, Long> {

    /** 사용자의 활성 credential이다. 활성 행은 사용자당 하나다(ux_apple_credentials_user_active). */
    Optional<AdminAppleCredential> findByUserIdAndDeletedAtIsNull(Long userId);

    /**
     * 엔티티 삭제로 행을 지운다. DELETE는 트랜잭션 커밋의 flush에서 나가며, 그 사이 행이 사라졌으면 행 수 검증이 실패해 탈퇴 전체가
     * 롤백된다.
     */
    void delete(AdminAppleCredential credential);
}

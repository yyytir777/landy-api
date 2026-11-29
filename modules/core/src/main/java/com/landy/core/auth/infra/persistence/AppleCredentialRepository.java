package com.landy.core.auth.infra.persistence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.landy.core.auth.domain.entity.AppleCredential;

@Repository
public interface AppleCredentialRepository extends JpaRepository<AppleCredential, Long> {

    Optional<AppleCredential> findBySubjectAndDeletedAtIsNull(String subject);

    Optional<AppleCredential> findByUserIdAndDeletedAtIsNull(Long userId);
}

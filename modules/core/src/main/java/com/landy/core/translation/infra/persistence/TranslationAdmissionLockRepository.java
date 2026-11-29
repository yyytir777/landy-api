package com.landy.core.translation.infra.persistence;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.Repository;

import com.landy.core.translation.domain.entity.TranslationAdmissionLock;

public interface TranslationAdmissionLockRepository extends Repository<TranslationAdmissionLock, Short> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TranslationAdmissionLock> findById(Short id);
}

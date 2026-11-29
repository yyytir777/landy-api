package com.landy.core.feedback.infra.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.landy.core.feedback.domain.entity.ContractRegistrationCancelFeedback;

@Repository
public interface ContractRegistrationCancelFeedbackRepository
        extends JpaRepository<ContractRegistrationCancelFeedback, Long> {}

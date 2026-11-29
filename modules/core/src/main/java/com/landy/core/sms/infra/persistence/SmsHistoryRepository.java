package com.landy.core.sms.infra.persistence;

import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.landy.core.sms.domain.entity.SmsHistory;

@Repository
public interface SmsHistoryRepository extends JpaRepository<SmsHistory, Long> {

    Slice<SmsHistory> findSliceByUserIdAndDeletedAtIsNull(Long userId, Pageable pageable);

    Optional<SmsHistory> findBySmsHistoryIdAndDeletedAtIsNull(Long smsHistoryId);
}

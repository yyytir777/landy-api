package com.landy.core.sms.infra.persistence;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.landy.core.sms.domain.entity.SmsRecipient;

@Repository
public interface SmsRecipientRepository extends JpaRepository<SmsRecipient, Long> {

    List<SmsRecipient> findAllBySmsHistoryIdAndDeletedAtIsNullOrderBySmsRecipientIdAsc(Long smsHistoryId);

    /** 목록 조회에서 이력마다 수신자를 따로 읽지 않도록 한 번에 가져온다(N+1 방지). */
    List<SmsRecipient> findAllBySmsHistoryIdInAndDeletedAtIsNullOrderBySmsRecipientIdAsc(
            Collection<Long> smsHistoryIds);
}

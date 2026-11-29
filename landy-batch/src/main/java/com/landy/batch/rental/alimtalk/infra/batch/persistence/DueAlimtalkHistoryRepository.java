package com.landy.batch.rental.alimtalk.infra.batch.persistence;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.core.rental.alimtalk.domain.entity.Alimtalk;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkRecipientType;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;

/** 납부일 후보 준비가 그날 이미 처리한 수신자를 거르는 배치 전용 조회다. */
public interface DueAlimtalkHistoryRepository extends Repository<Alimtalk, Long> {

    /**
     * 그날 같은 종류를 이미 보내기로 한 수신자 id다. 유니크 제약 위반 없이 걸러내기 위한 사전 조회일 뿐이며, 최종 중복
     * 방지는 부분 유니크 인덱스가 맡는다.
     */
    @Query("""
            select a.recipientId
            from Alimtalk a
            where a.recipientType = :recipientType
              and a.recipientId in :recipientIds
              and a.type = :type
              and a.targetDate = :targetDate
              and a.deletedAt is null
            """)
    List<Long> findRecipientIds(
            @Param("recipientType") AlimtalkRecipientType recipientType,
            @Param("recipientIds") Collection<Long> recipientIds,
            @Param("type") AlimtalkType type,
            @Param("targetDate") LocalDate targetDate);
}

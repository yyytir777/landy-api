package com.landy.admin.infra.persistence;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.landy.admin.domain.entity.AdminAlimtalk;
import com.landy.admin.domain.type.AdminAlimtalkRecipientType;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkTrigger;
import com.landy.admin.domain.type.AdminAlimtalkType;

/** 알림톡 발송 이력과 최근 제출 상태를 조립하는 관리자 전용 조회다. */
public interface AdminAlimtalkQueryRepository extends Repository<AdminAlimtalk, Long> {

    /** 종결 뒤 응답을 다시 만들 때 쓴다. 삭제 여부는 보지 않는다. */
    Optional<AdminAlimtalk> findById(Long alimtalkId);

    /**
     * 어드민 발송 이력 조회다. 생략한 조건은 전체를 뜻한다.
     *
     * <p>상태는 alimtalks가 아니라 가장 최근 시도가 소유하므로 outbox를 엔티티 조인으로 붙인다.
     *
     * <p>수신자는 종류와 함께 건다. 임대인에게도 알림톡을 보내게 되면 id 하나로는 임차인 42번과 임대인 42번이
     * 구분되지 않는다.
     */
    String BASE_QUERY = """
            select a, o
            from AdminAlimtalk a
            left join AdminAlimtalkOutbox o
                on o.alimtalkId = a.alimtalkId
               and o.deletedAt is null
               and o.alimtalkOutboxEventId = (
                    select max(latest.alimtalkOutboxEventId)
                    from AdminAlimtalkOutbox latest
                    where latest.alimtalkId = a.alimtalkId and latest.deletedAt is null
               )
            where a.deletedAt is null
              and (:userId is null or a.userId = :userId)
              and (:recipientId is null or (a.recipientType = :recipientType and a.recipientId = :recipientId))
              and (:type is null or a.type = :type)
              and (:triggerSource is null or a.triggerSource = :triggerSource)
              and (:status is null or o.status = :status)
              and (cast(:from as date) is null or a.targetDate >= :from)
              and (cast(:to as date) is null or a.targetDate <= :to)
            """;

    @Query(BASE_QUERY)
    Page<Object[]> findAllWithLatestAttemptByFilter(
            @Param("userId") Long userId,
            @Param("recipientType") AdminAlimtalkRecipientType recipientType,
            @Param("recipientId") Long recipientId,
            @Param("type") AdminAlimtalkType type,
            @Param("triggerSource") AdminAlimtalkTrigger triggerSource,
            @Param("status") AdminAlimtalkStatus status,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            Pageable pageable);

    @Query(BASE_QUERY + """
              and (:alimtalkId is null or a.alimtalkId = :alimtalkId)
              and (:messageId is null or o.messageId = :messageId)
              and (cast(:requestedStart as timestamp) is null or a.createdAt >= :requestedStart)
              and (cast(:requestedEnd as timestamp) is null or a.createdAt < :requestedEnd)
        """)
    Page<Object[]> findAllWithLatestAttemptByFilter(
            @Param("userId") Long userId,
            @Param("recipientType") AdminAlimtalkRecipientType recipientType,
            @Param("recipientId") Long recipientId,
            @Param("type") AdminAlimtalkType type,
            @Param("triggerSource") AdminAlimtalkTrigger triggerSource,
            @Param("status") AdminAlimtalkStatus status,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to,
            @Param("alimtalkId") Long alimtalkId,
            @Param("messageId") String messageId,
            @Param("requestedStart") LocalDateTime requestedStart,
            @Param("requestedEnd") LocalDateTime requestedEnd,
            Pageable pageable);
}

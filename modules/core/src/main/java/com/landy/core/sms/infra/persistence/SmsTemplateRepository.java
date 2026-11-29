package com.landy.core.sms.infra.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.sms.domain.entity.SmsTemplate;

@Repository
public interface SmsTemplateRepository extends JpaRepository<SmsTemplate, Long> {

    /**
     * 최근 사용한 템플릿이 먼저 오도록 정렬한다. 한 번도 쓰지 않은 템플릿(lastUsedAt is null)은 뒤로 보낸다.
     *
     * <p>null 정렬을 DB 기본값에 맡기면 PostgreSQL(기본 NULLS FIRST on DESC)과 테스트용 H2 설정이 갈리므로
     * {@code nulls last}를 명시한다.
     */
    @Query("""
            select t from SmsTemplate t
            where t.userId = :userId and t.deletedAt is null
            order by t.lastUsedAt desc nulls last, t.createdAt desc
            """)
    List<SmsTemplate> findAllActiveByUserId(@Param("userId") Long userId);

    Optional<SmsTemplate> findBySmsTemplateIdAndDeletedAtIsNull(Long smsTemplateId);
}

package com.landy.core.rental.alimtalk.infra.persistence;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.alimtalk.domain.entity.AlimtalkTemplate;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;

/** 발송 경로가 현재 설정을 읽는 저장소다. 운영자의 설정 변경은 landy-admin의 자체 매핑이 소유한다. */
@Repository
public interface AlimtalkTemplateRepository extends JpaRepository<AlimtalkTemplate, Long> {

    Optional<AlimtalkTemplate> findByTypeAndDeletedAtIsNull(AlimtalkType type);
}

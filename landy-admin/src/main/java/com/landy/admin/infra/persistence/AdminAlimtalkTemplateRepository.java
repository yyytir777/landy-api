package com.landy.admin.infra.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.repository.Repository;

import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.domain.type.AdminAlimtalkType;

/** 알림톡 설정 목록과 수정 대상의 관리자 조회다. 수정은 호출 트랜잭션의 변경 감지로 반영하고 행을 만들거나 지우지 않는다. */
public interface AdminAlimtalkTemplateRepository extends Repository<AdminAlimtalkTemplate, Long> {

    /** 삭제되지 않은 템플릿을 유형 순서로 조회한다. */
    List<AdminAlimtalkTemplate> findAllByDeletedAtIsNullOrderByTypeAsc();

    Optional<AdminAlimtalkTemplate> findByTypeAndDeletedAtIsNull(AdminAlimtalkType type);
}

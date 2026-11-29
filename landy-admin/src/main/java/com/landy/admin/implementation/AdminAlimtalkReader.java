package com.landy.admin.implementation;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.admin.application.dto.AdminAlimtalkListResponse;
import com.landy.admin.application.dto.AdminAlimtalkSearchCriteria;
import com.landy.admin.application.dto.AdminAlimtalkSummary;
import com.landy.admin.domain.entity.AdminAlimtalk;
import com.landy.admin.domain.entity.AdminAlimtalkOutbox;
import com.landy.admin.domain.entity.AdminAlimtalkTemplate;
import com.landy.admin.domain.type.AdminAlimtalkRecipientType;
import com.landy.admin.domain.type.AdminAlimtalkStatus;
import com.landy.admin.domain.type.AdminAlimtalkTrigger;
import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.infra.persistence.AdminAlimtalkOutboxRepository;
import com.landy.admin.infra.persistence.AdminAlimtalkQueryRepository;
import com.landy.admin.infra.persistence.AdminAlimtalkTemplateRepository;

@Component
@RequiredArgsConstructor
public class AdminAlimtalkReader {

    private static final Sort ALIMTALK_SORT = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("alimtalkId"));
    private static final Set<String> SORT_FIELDS = Set.of("alimtalkId", "createdAt", "updatedAt", "targetDate");

    private final AdminAlimtalkTemplateRepository adminAlimtalkTemplateRepository;
    private final AdminAlimtalkQueryRepository alimtalkQueryRepository;
    private final AdminAlimtalkOutboxRepository adminAlimtalkOutboxRepository;

    /** 설정 목록에서 삭제된 템플릿을 제외하고 유형 순으로 일관되게 보여 준다. */
    public List<AdminAlimtalkTemplate> templates() {
        return adminAlimtalkTemplateRepository.findAllByDeletedAtIsNullOrderByTypeAsc();
    }

    /** 발송 설정 조회·수정에 필요한 삭제되지 않은 유형별 템플릿을 확보하고 누락을 업무 오류로 처리한다. */
    public AdminAlimtalkTemplate findTemplate(AdminAlimtalkType type) {
        return adminAlimtalkTemplateRepository
                .findByTypeAndDeletedAtIsNull(type)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.ALIMTALK_TEMPLATE_NOT_FOUND));
    }

    /** 정산에 앞서 잠글 계정의 ID만 찾는다. 발송 이력을 변경하거나 다시 보내지 않는다. */
    public Long ownerId(Long alimtalkId) {
        AdminAlimtalk alimtalk = alimtalkQueryRepository
                .findById(alimtalkId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.ALIMTALK_NOT_FOUND));
        return alimtalk.getUserId();
    }

    /** 운영자가 화면에서 본 최신 시도만 종결하도록 삭제되지 않은 마지막 outbox를 찾는다. */
    public AdminAlimtalkOutbox latestAttempt(Long alimtalkId) {
        return adminAlimtalkOutboxRepository
                .findFirstByAlimtalkIdAndDeletedAtIsNullOrderByAlimtalkOutboxEventIdDesc(alimtalkId)
                .orElseThrow(() -> AdminException.of(AdminErrorCode.ALIMTALK_NOT_FOUND));
    }

    /** 종결 쿼리가 영속성 컨텍스트를 비운 뒤 알림톡과 처리한 시도를 다시 읽어 갱신된 상태를 응답한다. */
    public AdminAlimtalkSummary refreshedSummary(Long alimtalkId, Long outboxEventId) {
        AdminAlimtalk alimtalk = alimtalkQueryRepository.findById(alimtalkId).orElseThrow();
        AdminAlimtalkOutbox latestAttempt =
                adminAlimtalkOutboxRepository.findById(outboxEventId).orElseThrow();
        return AdminAlimtalkSummary.from(alimtalk, latestAttempt);
    }

    /** 임차인 수신 알림톡과 최신 발송 시도를 결합해 유형·발동 원인·결과별 운영 목록을 만든다. */
    public AdminAlimtalkListResponse getAlimtalks(
            Long userId,
            Long tenantId,
            AdminAlimtalkType type,
            AdminAlimtalkTrigger triggerSource,
            AdminAlimtalkStatus status,
            LocalDate from,
            LocalDate to,
            Pageable pageable) {
        Page<AdminAlimtalkSummary> result = alimtalkQueryRepository
                .findAllWithLatestAttemptByFilter(
                        userId,
                        AdminAlimtalkRecipientType.TENANT,
                        tenantId,
                        type,
                        triggerSource,
                        status,
                        from,
                        to,
                        AdminPageSort.normalize(pageable, ALIMTALK_SORT, SORT_FIELDS))
                .map(row -> AdminAlimtalkSummary.from((AdminAlimtalk) row[0], (AdminAlimtalkOutbox) row[1]));
        return AdminAlimtalkListResponse.from(result);
    }

    public AdminAlimtalkListResponse getAlimtalks(
            Long userId,
            Long tenantId,
            AdminAlimtalkType type,
            AdminAlimtalkTrigger triggerSource,
            AdminAlimtalkStatus status,
            LocalDate from,
            LocalDate to,
            AdminAlimtalkSearchCriteria search,
            Pageable pageable) {
        AdminSearchDates.validate(search.requestedFrom(), search.requestedTo());
        String messageId = search.messageId() == null || search.messageId().isBlank()
                ? null
                : search.messageId().trim();
        Page<AdminAlimtalkSummary> result = alimtalkQueryRepository
                .findAllWithLatestAttemptByFilter(
                        userId,
                        AdminAlimtalkRecipientType.TENANT,
                        tenantId,
                        type,
                        triggerSource,
                        status,
                        from,
                        to,
                        search.alimtalkId(),
                        messageId,
                        AdminSearchDates.start(search.requestedFrom()),
                        AdminSearchDates.endExclusive(search.requestedTo()),
                        AdminPageSort.normalize(pageable, ALIMTALK_SORT, SORT_FIELDS))
                .map(row -> AdminAlimtalkSummary.from((AdminAlimtalk) row[0], (AdminAlimtalkOutbox) row[1]));
        return AdminAlimtalkListResponse.from(result);
    }
}

package com.landy.core.rental.contact.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.global.account.ActiveUserChecker;
import com.landy.core.rental.contact.domain.entity.ManagementContact;
import com.landy.core.rental.contact.domain.entity.ManagementContactProperty;
import com.landy.core.rental.contact.domain.vo.ManagementContactDetails;
import com.landy.core.rental.contact.infra.persistence.ManagementContactPropertyRepository;
import com.landy.core.rental.contact.infra.persistence.ManagementContactRepository;
import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contact.application.dto.CreateManagementContactCommand;
import com.landy.usecases.rental.contact.application.dto.UpdateManagementContactCommand;

/**
 * 활성 사용자와 소유권을 검증하고 연락처와 연결을 원자적으로 변경한다.
 *
 * <p>한 사용자·한 기기의 흐름에서 탈퇴·건물 삭제와 연락처 쓰기를 직렬화하지 않는다. 검증 뒤 삭제가 끝나도
 * 이미 진행 중인 요청의 연락처나 연결이 남을 수 있으며, 조회는 삭제 계정과 삭제 건물을 제외한다.
 */
@Component
@RequiredArgsConstructor
public class ManagementContactWriter {

    private final ActiveUserChecker activeUserChecker;
    private final ManagementContactRepository managementContactRepository;
    private final ManagementContactPropertyRepository managementContactPropertyRepository;
    private final PropertyRepository propertyRepository;
    private final Clock clock;

    /** 연결 건물 전체를 검증한 뒤 연락처를 등록하므로 일부만 저장되는 상태를 만들지 않는다. */
    public Long create(Long userId, CreateManagementContactCommand command) {
        activeUserChecker.requireActiveUser(userId);
        ManagementContactDetails details =
                ManagementContactDetails.of(command.name(), command.phone(), command.serviceLabel(), command.memo());
        List<Long> propertyIds = validatePropertyIds(command.propertyIds());
        validateOwnedProperties(userId, propertyIds);
        ManagementContact contact = ManagementContact.create(userId, details);
        managementContactRepository.save(contact);
        List<ManagementContactProperty> links = propertyIds.stream()
                .map(propertyId -> ManagementContactProperty.create(contact.getManagementContactId(), propertyId))
                .toList();
        managementContactPropertyRepository.saveAll(links);
        return contact.getManagementContactId();
    }

    /** PATCH의 유지·비우기 의미를 적용하고 제외된 연결만 삭제하여 동일 요청의 링크 ID를 보존한다. */
    public ManagementContact update(Long userId, Long managementContactId, UpdateManagementContactCommand command) {
        activeUserChecker.requireActiveUser(userId);
        validatePatch(command);
        List<Long> propertyIds = command.propertyIds() == null ? null : validatePropertyIds(command.propertyIds());
        if (propertyIds != null) validateOwnedProperties(userId, propertyIds);
        ManagementContact contact = requireOwned(userId, managementContactId);
        if (contact.isDeleted()) throw BusinessException.of(ErrorCode.MANAGEMENT_CONTACT_NOT_FOUND);
        String serviceLabel = Boolean.TRUE.equals(command.clearServiceLabel())
                ? null
                : command.serviceLabel() == null ? contact.getServiceLabel() : command.serviceLabel();
        String memo = Boolean.TRUE.equals(command.clearMemo())
                ? null
                : command.memo() == null ? contact.getMemo() : command.memo();
        ManagementContactDetails details = ManagementContactDetails.of(
                command.name() == null ? contact.getName() : command.name(),
                command.phone() == null ? contact.getPhone() : command.phone(),
                serviceLabel,
                memo);
        contact.update(details);
        if (propertyIds != null) replaceLinks(contact.getManagementContactId(), propertyIds);
        // 변경 후 응답의 updatedAt은 auditing이 적용된 시각이어야 한다.
        managementContactRepository.flush();
        return contact;
    }

    /** 반복 삭제는 최초 삭제 시각을 유지하며 본인 연락처에 남은 모든 활성 연결도 함께 정리한다. */
    public void delete(Long userId, Long managementContactId) {
        activeUserChecker.requireActiveUser(userId);
        ManagementContact contact = requireOwned(userId, managementContactId);
        LocalDateTime now = LocalDateTime.now(clock);
        if (!contact.isDeleted()) contact.markDeleted(now);
        List<ManagementContactProperty> links =
                managementContactPropertyRepository.findAllByManagementContactIdAndDeletedAtIsNull(managementContactId);
        links.forEach(link -> link.markDeleted(now));
    }

    /** 반복 삭제를 위해 삭제 행도 읽되 타인 소유와 없는 ID를 구별해 노출하지 않는다. */
    private ManagementContact requireOwned(Long userId, Long managementContactId) {
        return managementContactRepository
                .findByManagementContactIdAndUserId(managementContactId, userId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.MANAGEMENT_CONTACT_NOT_FOUND));
    }

    /** 중복·null·음수 ID를 거부하고 연결 건물 ID를 오름차순으로 정렬한다. */
    private List<Long> validatePropertyIds(List<Long> propertyIds) {
        if (propertyIds == null
                || propertyIds.stream().anyMatch(id -> id == null || id <= 0)
                || new HashSet<>(propertyIds).size() != propertyIds.size()) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }
        return propertyIds.stream().sorted().toList();
    }

    /** 연결할 모든 건물이 현재 활성 상태이고 요청 사용자 소유인지 확인한다. */
    private void validateOwnedProperties(Long userId, List<Long> propertyIds) {
        for (Long propertyId : propertyIds) {
            Property property = propertyRepository
                    .findByPropertyIdAndDeletedAtIsNull(propertyId)
                    .orElseThrow(() -> BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND));
            if (!Objects.equals(property.getUserId(), userId)) throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
        }
    }

    /** clear와 새 값의 충돌, 공백 선택값, 변경 필드가 없는 요청을 명시적인 입력 오류로 반환한다. */
    private void validatePatch(UpdateManagementContactCommand command) {
        boolean clearServiceLabel = Boolean.TRUE.equals(command.clearServiceLabel());
        boolean clearMemo = Boolean.TRUE.equals(command.clearMemo());
        if ((clearServiceLabel && command.serviceLabel() != null)
                || (clearMemo && command.memo() != null)
                || (command.serviceLabel() != null && command.serviceLabel().isBlank())
                || (command.memo() != null && command.memo().isBlank())
                || (command.name() == null
                        && command.phone() == null
                        && command.serviceLabel() == null
                        && command.memo() == null
                        && command.propertyIds() == null
                        && !clearServiceLabel
                        && !clearMemo)) {
            throw BusinessException.of(ErrorCode.REQUEST_BODY_INVALID);
        }
    }

    /** 남겨둔 링크는 재생성하지 않고 새로 연결할 링크와 제외할 링크만 변경한다. */
    private void replaceLinks(Long managementContactId, List<Long> propertyIds) {
        List<ManagementContactProperty> existingLinks =
                managementContactPropertyRepository.findAllByManagementContactIdAndDeletedAtIsNull(managementContactId);
        Set<Long> desiredIds = new HashSet<>(propertyIds);
        Set<Long> existingIds = existingLinks.stream()
                .map(ManagementContactProperty::getPropertyId)
                .collect(Collectors.toSet());
        LocalDateTime now = LocalDateTime.now(clock);
        existingLinks.stream()
                .filter(link -> !desiredIds.contains(link.getPropertyId()))
                .forEach(link -> link.markDeleted(now));
        List<ManagementContactProperty> additions = propertyIds.stream()
                .filter(propertyId -> !existingIds.contains(propertyId))
                .map(propertyId -> ManagementContactProperty.create(managementContactId, propertyId))
                .toList();
        managementContactPropertyRepository.saveAll(additions);
    }
}

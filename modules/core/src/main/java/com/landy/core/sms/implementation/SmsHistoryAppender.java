package com.landy.core.sms.implementation;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.rental.property.domain.entity.Property;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.core.rental.room.implementation.RoomNameResolver;
import com.landy.core.rental.tenant.domain.entity.Tenant;
import com.landy.core.rental.tenant.infra.persistence.TenantRepository;
import com.landy.core.sms.domain.entity.SmsHistory;
import com.landy.core.sms.domain.entity.SmsRecipient;
import com.landy.core.sms.domain.entity.SmsTemplate;
import com.landy.core.sms.infra.persistence.SmsHistoryRepository;
import com.landy.core.sms.infra.persistence.SmsRecipientRepository;
import com.landy.core.sms.infra.persistence.SmsTemplateRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.sms.application.dto.CreateSmsHistoryCommand;
import com.landy.usecases.sms.application.dto.SmsHistoryResponse;

/** 모든 수신자의 소유권을 검증한 뒤 발송 당시 스냅샷을 같은 트랜잭션에 기록한다. */
@Component
@RequiredArgsConstructor
public class SmsHistoryAppender {

    private final SmsHistoryRepository smsHistoryRepository;
    private final SmsRecipientRepository smsRecipientRepository;
    private final SmsTemplateRepository smsTemplateRepository;
    private final TenantRepository tenantRepository;
    private final PropertyRepository propertyRepository;
    private final RoomNameResolver roomNameResolver;
    private final Clock clock;

    /**
     * 템플릿 사용 시각을 반영하고 모든 수신자의 임차인·건물 소유권을 확인한 뒤 본문과 표시 정보 스냅샷을 저장한다.
     */
    public SmsHistoryResponse createHistory(Long userId, CreateSmsHistoryCommand command) {
        LocalDateTime now = LocalDateTime.now(clock);
        Long smsTemplateId = command.smsTemplateId();
        if (smsTemplateId != null) {
            SmsTemplate template = getAccessibleTemplate(userId, smsTemplateId);
            template.markUsedAt(now);
        }

        // history를 만들기 전에 모든 수신자의 임차인·건물 소유권을 검증해 부분 저장을 막는다.
        Map<Long, Tenant> tenantsById = loadAccessibleTenants(userId, command);
        Map<Long, Property> propertiesById = loadAccessibleProperties(userId, tenantsById.values());
        List<Long> roomIds =
                tenantsById.values().stream().map(Tenant::getRoomId).toList();
        Map<Long, String> roomNames = roomNameResolver.resolveAll(roomIds);
        SmsHistory newHistory = SmsHistory.builder()
                .userId(userId)
                .smsTemplateId(smsTemplateId)
                .title(command.title())
                .body(command.body())
                .build();
        SmsHistory history = smsHistoryRepository.save(newHistory);

        // 이후 임차인·건물명이 바뀌어도 발송 당시 수신자 정보가 남도록 스냅샷으로 저장한다.
        List<SmsRecipient> recipients = command.recipients().stream()
                .map(recipient ->
                        toRecipient(history.getSmsHistoryId(), tenantsById, propertiesById, roomNames, recipient))
                .toList();
        smsRecipientRepository.saveAll(recipients);

        return SmsResponseMapper.toHistoryResponse(history, recipients);
    }

    /**
     * 활성 템플릿의 존재와 소유권을 확인해 다른 사용자의 템플릿으로 이력을 남기지 못하게 한다.
     */
    private SmsTemplate getAccessibleTemplate(Long userId, Long smsTemplateId) {
        SmsTemplate template = smsTemplateRepository
                .findBySmsTemplateIdAndDeletedAtIsNull(smsTemplateId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.SMS_TEMPLATE_NOT_FOUND));
        if (!Objects.equals(template.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.SMS_TEMPLATE_FORBIDDEN);
        }

        return template;
    }

    /**
     * 중복을 제거한 수신 임차인을 일괄 조회하고 모두 요청자 소유인지 확인해 부분 이력 저장을 막는다.
     */
    private Map<Long, Tenant> loadAccessibleTenants(Long userId, CreateSmsHistoryCommand command) {
        List<Long> tenantIds = command.recipients().stream()
                .map(CreateSmsHistoryCommand.Recipient::tenantId)
                .distinct()
                .toList();
        List<Tenant> tenants = tenantRepository.findAllByTenantIdInAndDeletedAtIsNull(tenantIds);
        Map<Long, Tenant> tenantsById =
                tenants.stream().collect(Collectors.toMap(Tenant::getTenantId, Function.identity()));

        for (Long tenantId : tenantIds) {
            Tenant tenant = tenantsById.get(tenantId);
            if (tenant == null) {
                throw BusinessException.of(ErrorCode.TENANT_NOT_FOUND);
            }
            if (!Objects.equals(tenant.getUserId(), userId)) {
                throw BusinessException.of(ErrorCode.TENANT_FORBIDDEN);
            }
        }

        return tenantsById;
    }

    /**
     * 수신 임차인의 건물을 일괄 조회하고 활성 상태와 소유권을 검증한다.
     */
    private Map<Long, Property> loadAccessibleProperties(Long userId, Collection<Tenant> tenants) {
        List<Long> propertyIds =
                tenants.stream().map(Tenant::getPropertyId).distinct().toList();
        List<Property> properties = propertyRepository.findAllByPropertyIdInAndDeletedAtIsNull(propertyIds);
        Map<Long, Property> propertiesById =
                properties.stream().collect(Collectors.toMap(Property::getPropertyId, Function.identity()));

        for (Long propertyId : propertyIds) {
            Property property = propertiesById.get(propertyId);
            if (property == null) {
                throw BusinessException.of(ErrorCode.PROPERTY_NOT_FOUND);
            }
            if (!Objects.equals(property.getUserId(), userId)) {
                throw BusinessException.of(ErrorCode.PROPERTY_FORBIDDEN);
            }
        }

        return propertiesById;
    }

    /**
     * 검증된 임차인·건물·호실의 표시값을 복사해 이후 원본 변경에도 발송 당시 수신자 이력을 유지한다.
     */
    private SmsRecipient toRecipient(
            Long smsHistoryId,
            Map<Long, Tenant> tenantsById,
            Map<Long, Property> propertiesById,
            Map<Long, String> roomNames,
            CreateSmsHistoryCommand.Recipient command) {
        Tenant tenant = tenantsById.get(command.tenantId());
        Property property = propertiesById.get(tenant.getPropertyId());

        return SmsRecipient.builder()
                .smsHistoryId(smsHistoryId)
                .tenantId(tenant.getTenantId())
                .propertyId(property.getPropertyId())
                .propertyName(property.getName())
                .tenantName(tenant.getName())
                .roomNumber(roomNames.get(tenant.getRoomId()))
                .build();
    }
}

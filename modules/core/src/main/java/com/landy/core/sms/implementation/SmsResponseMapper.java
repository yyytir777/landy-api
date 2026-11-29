package com.landy.core.sms.implementation;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.Collectors;

import com.landy.core.sms.domain.entity.SmsHistory;
import com.landy.core.sms.domain.entity.SmsRecipient;
import com.landy.core.sms.domain.entity.SmsTemplate;
import com.landy.usecases.sms.application.dto.SmsHistoryResponse;
import com.landy.usecases.sms.application.dto.SmsHistorySummaryResponse;
import com.landy.usecases.sms.application.dto.SmsRecipientResponse;
import com.landy.usecases.sms.application.dto.SmsTemplateResponse;

/** 조회된 문자 템플릿과 발송 당시 스냅샷을 공개 응답으로 변환한다. */
public final class SmsResponseMapper {

    private static final int BODY_PREVIEW_LIMIT = 62;

    private SmsResponseMapper() {}

    /** 템플릿의 본문·사용 시각·감사 시각을 그대로 응답한다. */
    public static SmsTemplateResponse toTemplateResponse(SmsTemplate template) {
        return SmsTemplateResponse.of(
                template.getSmsTemplateId(),
                template.getName(),
                template.getBody(),
                template.getLastUsedAt(),
                template.getCreatedAt(),
                template.getUpdatedAt());
    }

    /** 발송 당시 저장한 수신자 정보를 반환해 현재 임차인 변경이 과거 이력에 영향을 주지 않게 한다. */
    public static SmsRecipientResponse toRecipientResponse(SmsRecipient recipient) {
        return SmsRecipientResponse.of(
                recipient.getTenantId(),
                recipient.getTenantName(),
                recipient.getRoomNumber(),
                recipient.getPropertyId(),
                recipient.getPropertyName());
    }

    /** 저장된 수신자 순서를 유지하여 문자 이력 상세를 조립한다. */
    public static SmsHistoryResponse toHistoryResponse(SmsHistory history, List<SmsRecipient> recipients) {
        List<SmsRecipientResponse> recipientResponses =
                recipients.stream().map(SmsResponseMapper::toRecipientResponse).toList();
        return SmsHistoryResponse.of(
                history.getSmsHistoryId(),
                history.getSmsTemplateId(),
                history.getTitle(),
                history.getBody(),
                recipientResponses,
                history.getCreatedAt(),
                history.getUpdatedAt());
    }

    /** 최초 등장 순서로 건물명을 중복 제거하고 기존 길이의 본문 미리보기를 목록에 담는다. */
    public static SmsHistorySummaryResponse toHistorySummaryResponse(
            SmsHistory history, List<SmsRecipient> recipients) {
        List<String> propertyNames = recipients.stream()
                .map(SmsRecipient::getPropertyName)
                .collect(Collectors.toCollection(LinkedHashSet::new))
                .stream()
                .toList();
        String bodyPreview = bodyPreview(history.getBody());
        return SmsHistorySummaryResponse.of(
                history.getSmsHistoryId(),
                history.getSmsTemplateId(),
                history.getTitle(),
                bodyPreview,
                propertyNames,
                recipients.size(),
                history.getCreatedAt());
    }

    /** 목록에서는 줄바꿈을 공백으로 바꾸고 긴 본문을 기존 62자 기준으로 줄인다. */
    private static String bodyPreview(String body) {
        String normalized = body.replace('\n', ' ').replace('\r', ' ');
        if (normalized.length() <= BODY_PREVIEW_LIMIT) return normalized;
        return normalized.substring(0, BODY_PREVIEW_LIMIT) + "…";
    }
}

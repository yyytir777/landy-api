package com.landy.core.sms.implementation;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.core.sms.domain.entity.SmsHistory;
import com.landy.core.sms.domain.entity.SmsRecipient;
import com.landy.core.sms.infra.persistence.SmsHistoryRepository;
import com.landy.core.sms.infra.persistence.SmsRecipientRepository;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.sms.application.dto.SmsHistoryListResponse;
import com.landy.usecases.sms.application.dto.SmsHistoryResponse;
import com.landy.usecases.sms.application.dto.SmsHistorySummaryResponse;

/** 문자 이력을 정해진 정렬·페이지 상한과 스냅샷 응답으로 조회한다. */
@Component
@RequiredArgsConstructor
public class SmsHistoryReader {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Sort HISTORY_SORT = Sort.by(Sort.Direction.DESC, "createdAt");
    private final SmsHistoryRepository smsHistoryRepository;
    private final SmsRecipientRepository smsRecipientRepository;

    /**
     * 생성 시각 역순의 이력 페이지와 수신자를 묶어 목록 요약을 만든다.
     */
    public SmsHistoryListResponse getHistories(Long userId, PageQuery pageQuery) {
        Pageable historyPage = toHistoryPageable(pageQuery);
        Slice<SmsHistory> histories = smsHistoryRepository.findSliceByUserIdAndDeletedAtIsNull(userId, historyPage);
        List<Long> historyIds =
                histories.stream().map(SmsHistory::getSmsHistoryId).toList();
        List<SmsRecipient> recipients =
                smsRecipientRepository.findAllBySmsHistoryIdInAndDeletedAtIsNullOrderBySmsRecipientIdAsc(historyIds);
        Map<Long, List<SmsRecipient>> recipientsByHistoryId =
                recipients.stream().collect(Collectors.groupingBy(SmsRecipient::getSmsHistoryId));

        List<SmsHistorySummaryResponse> items = histories.stream()
                .map(history -> SmsResponseMapper.toHistorySummaryResponse(
                        history, recipientsByHistoryId.getOrDefault(history.getSmsHistoryId(), List.of())))
                .toList();
        return SmsHistoryListResponse.of(items, histories.getNumber() + 1, histories.getSize(), histories.hasNext());
    }

    /**
     * 사용자 소유 이력과 저장 당시 수신자 정보를 합쳐 상세를 반환한다.
     */
    public SmsHistoryResponse getHistory(Long userId, Long smsHistoryId) {
        SmsHistory history = getAccessibleHistory(userId, smsHistoryId);
        List<SmsRecipient> recipients =
                smsRecipientRepository.findAllBySmsHistoryIdAndDeletedAtIsNullOrderBySmsRecipientIdAsc(smsHistoryId);
        return SmsResponseMapper.toHistoryResponse(history, recipients);
    }

    /**
     * 삭제되지 않은 이력의 소유자를 확인하고 부재와 권한 부족을 구분한다.
     */
    private SmsHistory getAccessibleHistory(Long userId, Long smsHistoryId) {
        SmsHistory history = smsHistoryRepository
                .findBySmsHistoryIdAndDeletedAtIsNull(smsHistoryId)
                .orElseThrow(() -> BusinessException.of(ErrorCode.SMS_HISTORY_NOT_FOUND));
        if (!Objects.equals(history.getUserId(), userId)) {
            throw BusinessException.of(ErrorCode.SMS_HISTORY_FORBIDDEN);
        }

        return history;
    }

    /**
     * 요청 페이지 번호는 유지하고 한 번에 최대 100건을 생성 시각 역순으로 읽게 한다.
     */
    private Pageable toHistoryPageable(PageQuery pageQuery) {
        int clampedSize = Math.min(pageQuery.size(), MAX_PAGE_SIZE);
        return PageRequest.of(pageQuery.pageIndex(), clampedSize, HISTORY_SORT);
    }
}

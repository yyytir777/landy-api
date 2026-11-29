package com.landy.core.sms.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.core.sms.implementation.SmsHistoryAppender;
import com.landy.core.sms.implementation.SmsHistoryReader;
import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.sms.application.SmsHistoryUseCase;
import com.landy.usecases.sms.application.dto.CreateSmsHistoryCommand;
import com.landy.usecases.sms.application.dto.SmsHistoryListResponse;
import com.landy.usecases.sms.application.dto.SmsHistoryResponse;

/** 문자 기록의 저장·조회 단계를 선택하고 요청 단위의 트랜잭션을 연다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SmsHistoryService implements SmsHistoryUseCase {

    private final SmsHistoryAppender smsHistoryAppender;
    private final SmsHistoryReader smsHistoryReader;

    @Transactional
    @Override
    public SmsHistoryResponse createHistory(Long userId, CreateSmsHistoryCommand command) {
        return smsHistoryAppender.createHistory(userId, command);
    }

    @Override
    public SmsHistoryListResponse getHistories(Long userId, PageQuery pageQuery) {
        return smsHistoryReader.getHistories(userId, pageQuery);
    }

    @Override
    public SmsHistoryResponse getHistory(Long userId, Long smsHistoryId) {
        return smsHistoryReader.getHistory(userId, smsHistoryId);
    }
}

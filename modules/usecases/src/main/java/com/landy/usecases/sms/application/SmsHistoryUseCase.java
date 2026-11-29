package com.landy.usecases.sms.application;

import com.landy.usecases.global.application.query.PageQuery;
import com.landy.usecases.sms.application.dto.CreateSmsHistoryCommand;
import com.landy.usecases.sms.application.dto.SmsHistoryListResponse;
import com.landy.usecases.sms.application.dto.SmsHistoryResponse;

/** 사용자 문자 발송 기록의 저장과 목록·상세 조회를 제공하는 공개 계약이다. */
public interface SmsHistoryUseCase {

    /**
     * 문자 이력과 수신자 스냅샷을 하나의 쓰기 트랜잭션으로 저장한다.
     */
    SmsHistoryResponse createHistory(Long userId, CreateSmsHistoryCommand command);

    /**
     * 사용자 문자 이력의 페이지와 수신자 요약을 같은 읽기 트랜잭션에서 조회한다.
     */
    SmsHistoryListResponse getHistories(Long userId, PageQuery pageQuery);

    /**
     * 이력 소유권을 확인하는 조회 작업을 통해 본문과 수신자 스냅샷을 반환한다.
     */
    SmsHistoryResponse getHistory(Long userId, Long smsHistoryId);
}

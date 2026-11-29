package com.landy.batch.rental.alimtalk.application.dto;

import java.time.YearMonth;

/**
 * 준비 단계에서 발송 자격을 확인한 임차인 한 명이다.
 *
 * <p>이력 저장에 필요한 값만 담는다. 수신 번호·본문 같은 개인정보는 옮기지 않으며, 실제 발송 문구는 제출 직전에
 * 원천 데이터로 다시 조립한다.
 */
public record DueAlimtalkCandidate(Long tenantId, YearMonth billingMonth, long amount) {}

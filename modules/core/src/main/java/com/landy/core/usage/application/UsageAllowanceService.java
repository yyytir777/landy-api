package com.landy.core.usage.application;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.usage.implementation.UsageAllowanceManager;
import com.landy.usecases.usage.application.UsageAllowanceUseCase;
import com.landy.usecases.usage.application.dto.UsageAllowanceResponse;

/** 사용자용 무료 횟수와 구독 무제한 조회를 조립한다. */
@Service
@RequiredArgsConstructor
public class UsageAllowanceService implements UsageAllowanceUseCase {

    private final UsageAllowanceManager usageAllowanceManager;

    /** 최초 제공·이전 잔량과 현재 구독 근거를 반영한 사용 가능 횟수를 반환한다. */
    @Override
    public UsageAllowanceResponse getAllowances(Long userId) {
        return usageAllowanceManager.read(userId);
    }
}

package com.landy.usecases.usage.application;

import com.landy.usecases.usage.application.dto.UsageAllowanceResponse;

/** 계정 관리와 비용이 발생하는 기능의 무료 횟수를 조회한다. */
public interface UsageAllowanceUseCase {

    UsageAllowanceResponse getAllowances(Long userId);
}

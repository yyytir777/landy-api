package com.landy.usecases.user.application.dto;

import com.landy.usecases.user.application.type.ExternalWithdrawalReason;

/** 선택한 탈퇴 사유와 직접 입력을 전달한다. 두 값 모두 생략할 수 있다. */
public record UserWithdrawalCommand(ExternalWithdrawalReason reason, String reasonDetail) {}

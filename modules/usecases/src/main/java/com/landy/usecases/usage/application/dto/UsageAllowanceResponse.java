package com.landy.usecases.usage.application.dto;

import java.time.Instant;

/** remaining은 바로 사용 가능한 무료 횟수이며 reserved는 이미 요청한 업무에 예약된 횟수다. */
public record UsageAllowanceResponse(Allowance alimtalk, Allowance contractRegistration) {

    public static UsageAllowanceResponse of(Allowance alimtalk, Allowance contractRegistration) {
        return new UsageAllowanceResponse(alimtalk, contractRegistration);
    }

    public record Allowance(
            int remaining, int reserved, boolean unlimited, int monthlyGrant, int freeLimit, Instant nextRefillAt) {

        public static Allowance of(
                int remaining, int reserved, boolean unlimited, int monthlyGrant, int freeLimit, Instant nextRefillAt) {
            return new Allowance(remaining, reserved, unlimited, monthlyGrant, freeLimit, nextRefillAt);
        }
    }
}

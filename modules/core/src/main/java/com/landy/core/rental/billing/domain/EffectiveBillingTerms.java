package com.landy.core.rental.billing.domain;

import java.time.LocalDate;

public record EffectiveBillingTerms(Long policyId, LocalDate effectiveFromMonth, BillingTerms terms) {}

package com.landy.admin.application.readmodel;

import java.time.LocalDate;

/** 페이지에 이미 선택된 임차인·청구월 그룹의 키다. */
public record AdminPaymentDuplicateKey(Long tenantId, LocalDate billingMonth) {}

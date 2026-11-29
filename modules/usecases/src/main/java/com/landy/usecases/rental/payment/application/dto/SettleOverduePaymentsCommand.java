package com.landy.usecases.rental.payment.application.dto;

import java.time.LocalDate;

/** 연체 회차 일괄 납부 처리의 대상과 납부일이다. */
public record SettleOverduePaymentsCommand(Long tenantId, LocalDate paidAt) {}

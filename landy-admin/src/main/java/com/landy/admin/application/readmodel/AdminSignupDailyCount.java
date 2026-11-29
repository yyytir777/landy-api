package com.landy.admin.application.readmodel;

import java.time.LocalDate;

/** users 원장에서 가입이 있었던 서울 날짜와 해당 날짜의 행 수다. */
public record AdminSignupDailyCount(LocalDate date, long count) {}

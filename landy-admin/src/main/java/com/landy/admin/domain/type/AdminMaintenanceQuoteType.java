package com.landy.admin.domain.type;

/** 업체 응답의 견적 형태다. {@code maintenance_quotes.quote_type} 저장값이자 관리자 요청·응답 값이며 상수를 core와 같게 둔다. */
public enum AdminMaintenanceQuoteType {
    RANGE,
    SITE_VISIT_REQUIRED
}

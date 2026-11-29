package com.landy.admin.global.entity;

import java.time.LocalDateTime;

/**
 * 기반 엔티티 없이 같은 테이블의 일부 컬럼만 매핑하는 관리자 엔티티를 재현한다. 감사 시각 필드를 직접 두고
 * {@link AdminAuditable}로 리스너의 시각을 받는다.
 *
 * <p>매핑은 {@code admin-partial-audit-probe-orm.xml}이 감사 리스너 테스트에서만 등록한다. 애너테이션을 두지 않아 같은 테스트
 * classpath를 스캔하는 다른 컨텍스트에는 엔티티로 잡히지 않는다.
 */
public class AdminPartialAuditProbe implements AdminAuditable {

    private Long id;
    private String label;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    protected AdminPartialAuditProbe() {}

    public AdminPartialAuditProbe(String label) {
        this.label = label;
    }

    public Long getId() {
        return id;
    }

    public void rename(String label) {
        this.label = label;
    }

    @Override
    public void auditPersist(LocalDateTime now) {
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @Override
    public void auditUpdate(LocalDateTime now) {
        updatedAt = now;
    }
}

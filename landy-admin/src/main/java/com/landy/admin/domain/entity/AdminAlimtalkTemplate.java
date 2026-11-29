package com.landy.admin.domain.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.DynamicUpdate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.admin.domain.type.AdminAlimtalkType;
import com.landy.admin.global.entity.AdminBaseEntity;

/**
 * 운영자가 수정하는 알림톡 채널·템플릿·본문 행이다. 발송 경로는 같은 행을 읽기 전용 매핑으로 매번 읽고, 설정 목록과 수정은
 * landy-admin이 소유한다.
 *
 * <p>관리자는 행을 만들지 않는다(종류별 행은 마이그레이션이 만든다). 종류는 행의 식별자라 바꾸지 않는다. 공통 컬럼 정의는
 * core 매핑과 같게 두어 테스트 H2 스키마(create-drop)가 어느 매핑을 먼저 읽어도 같아지게 한다.
 */
@Entity(name = "AdminAlimtalkTemplate")
@Table(name = "alimtalk_templates")
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminAlimtalkTemplate extends AdminBaseEntity {

    // 관리자는 행을 만들지 않는다. 생성 전략은 스키마 생성 시 core 매핑과 같은 IDENTITY 키를 유지하려고 맞춘다.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "alimtalk_template_id")
    private Long alimtalkTemplateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 16, insertable = false, updatable = false)
    private AdminAlimtalkType type;

    /** Solapi에 연동한 카카오톡 채널 ID다. */
    @Column(name = "pf_id", nullable = false, length = 64)
    private String pfId;

    @Column(name = "template_id", nullable = false, length = 64)
    private String templateId;

    @Column(name = "body", nullable = false)
    private String body;

    @Column(name = "provider_snapshot", columnDefinition = "TEXT")
    private String providerSnapshot;

    @Column(name = "synced_at")
    private LocalDateTime syncedAt;

    @Column(name = "enabled", nullable = false)
    private Boolean enabled;

    /** 운영자가 관리하는 설정만 변경한다. 승인 본문은 가져온 원본으로만 바뀐다. */
    public void updateConfiguration(String pfId, String templateId, Boolean enabled) {
        if (pfId != null) {
            this.pfId = pfId;
        }
        if (templateId != null) {
            this.templateId = templateId;
        }
        if (enabled != null) {
            this.enabled = enabled;
        }
    }

    public void replaceSnapshot(String providerSnapshot, String content, LocalDateTime syncedAt) {
        this.providerSnapshot = providerSnapshot;
        this.body = content;
        this.syncedAt = syncedAt;
    }

    /** 같은 승인 ID가 지원하지 않는 원본으로 바뀌면 예전 원본으로 계속 보내지 않는다. */
    public void invalidateSnapshot() {
        this.providerSnapshot = null;
        this.syncedAt = null;
    }
}

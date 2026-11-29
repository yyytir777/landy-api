package com.landy.core.rental.alimtalk.domain.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Immutable;
import org.springframework.util.StringUtils;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import com.landy.core.global.entity.BaseEntity;
import com.landy.core.rental.alimtalk.domain.type.AlimtalkType;

/**
 * 알림톡 한 종류의 채널·템플릿 설정과 관리자 동기화가 보존한 승인 스냅샷이다.
 *
 * <p>설정 파일이 아니라 DB가 소유한다. 운영 중에 채널을 바꾸거나 템플릿을 교체할 때 재배포를 기다리지 않아야 하고,
 * 바뀐 값이 실제 발송과 임대인 미리보기에 동시에 적용돼야 하기 때문이다.
 *
 * <p>{@code body}는 구 실행 호환용 표시 사본이다. 새 발송·미리보기는 {@code providerSnapshot}만 읽으며,
 * 동기화되지 않은 행을 기존 본문으로 보완하지 않는다.
 *
 * <p>발송 경로는 읽기만 하므로 변경 규칙을 두지 않는다. 운영자의 설정 변경은 landy-admin이 같은 테이블의 자체 매핑으로
 * 처리한다. 읽기 전용으로 고정해 오래된 인스턴스가 운영자의 변경을 전체 컬럼 UPDATE로 덮어쓰지 못하게 한다.
 */
@Entity
@Table(name = "alimtalk_templates")
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AlimtalkTemplate extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "alimtalk_template_id")
    private Long alimtalkTemplateId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 16)
    private AlimtalkType type;

    /** Solapi에 연동한 카카오톡 채널 ID다. */
    @Column(name = "pf_id", nullable = false, length = 64)
    private String pfId;

    @Column(name = "template_id", nullable = false, length = 64)
    private String templateId;

    @Column(name = "body", nullable = false)
    private String body;

    /** 승인된 NONE/TEXT 원본의 schemaVersion 1 JSON이다. 기존 body는 구 실행 호환용으로만 남긴다. */
    @Column(name = "provider_snapshot", columnDefinition = "TEXT")
    private String providerSnapshot;

    @Column(name = "synced_at")
    private LocalDateTime syncedAt;

    @Column(name = "enabled", nullable = false)
    private Boolean enabled;

    private AlimtalkTemplate(
            AlimtalkType type,
            String pfId,
            String templateId,
            String body,
            boolean enabled,
            String providerSnapshot,
            LocalDateTime syncedAt) {
        this.type = type;
        this.pfId = pfId;
        this.templateId = templateId;
        this.body = body;
        this.enabled = enabled;
        this.providerSnapshot = providerSnapshot;
        this.syncedAt = syncedAt;
    }

    /**
     * 운영 행은 마이그레이션이 만든다. 이 팩토리는 같은 초기 상태를 코드에서 재현해야 할 때만 쓴다.
     */
    public static AlimtalkTemplate of(AlimtalkType type, String pfId, String templateId, String body, boolean enabled) {
        return of(type, pfId, templateId, body, enabled, null, null);
    }

    public static AlimtalkTemplate of(
            AlimtalkType type,
            String pfId,
            String templateId,
            String body,
            boolean enabled,
            String providerSnapshot,
            LocalDateTime syncedAt) {
        return new AlimtalkTemplate(type, pfId, templateId, body, enabled, providerSnapshot, syncedAt);
    }

    /** 승인 스냅샷 검증 전에 확인하는 행 설정 조건이다. 승인·식별자·형태는 provider가 추가 검증한다. */
    public boolean isSendable() {
        return Boolean.TRUE.equals(enabled)
                && StringUtils.hasText(pfId)
                && StringUtils.hasText(templateId)
                && StringUtils.hasText(providerSnapshot)
                && syncedAt != null;
    }
}

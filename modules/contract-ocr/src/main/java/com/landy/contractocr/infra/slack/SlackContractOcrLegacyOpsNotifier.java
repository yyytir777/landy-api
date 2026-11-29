package com.landy.contractocr.infra.slack;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import lombok.extern.slf4j.Slf4j;

/**
 * 이전 manual worker 결과의 자동 등록이 거절된 문서를 계약서 검수 채널로 알린다.
 * 사용자 흐름이 아니라 운영자 대상이므로 best-effort다: 알림 비활성화 또는 webhook 미설정이면 건너뛰고 실패는 로그만 남긴다.
 */
@Slf4j
@Component("contractOcrSlackLegacyOpsNotifier")
public class SlackContractOcrLegacyOpsNotifier {

    private final boolean enabled;
    private final String webhookUrl;
    private final String adminBaseUrl;
    private final ContractOcrSlackWebhookClient slackWebhookClient;

    public SlackContractOcrLegacyOpsNotifier(
            @Value("${slack.contract.enabled:true}") boolean enabled,
            @Value("${slack.contract.webhook-url:}") String webhookUrl,
            @Value("${admin.web-url:}") String adminBaseUrl,
            ContractOcrSlackWebhookClient slackWebhookClient) {
        this.enabled = enabled;
        this.webhookUrl = webhookUrl;
        this.adminBaseUrl = StringUtils.hasText(adminBaseUrl) ? adminBaseUrl.replaceFirst("/+$", "") : "";
        this.slackWebhookClient = slackWebhookClient;
    }

    public void notifyAutoRegisterFallback(String documentId, String reason) {
        if (!enabled) {
            log.debug("[ContractManual] 자동 등록 실패 Slack 경고 비활성화: documentId={}", documentId);
            return;
        }
        if (!StringUtils.hasText(webhookUrl)) {
            log.warn("[ContractManual] 자동 등록 실패 경고를 보낼 webhook이 없습니다: documentId={}", documentId);
            return;
        }
        String base = """
                ⚠️ 계약서 자동 등록 실패 — 어드민 재확인이 필요합니다.
                documentId: %s
                사유: %s
                """.formatted(documentId, reason);
        String message = adminBaseUrl.isEmpty()
                ? base.strip()
                : (base + "확인하기: %s/contract-documents/%s".formatted(adminBaseUrl, documentId)).strip();
        try {
            slackWebhookClient.post(webhookUrl, message);
        } catch (RuntimeException e) {
            log.warn("[ContractManual] 자동 등록 실패 Slack 경고 발송 실패: documentId={}", documentId, e);
        }
    }
}

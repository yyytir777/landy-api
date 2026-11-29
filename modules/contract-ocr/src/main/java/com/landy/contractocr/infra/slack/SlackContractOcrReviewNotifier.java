package com.landy.contractocr.infra.slack;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import lombok.extern.slf4j.Slf4j;

/**
 * 관리자 재시도로 다시 검수를 기다리는 계약서를 Slack 검수 채널로 알린다. OCR worker나 processing-mode와 무관하다.
 *
 * <p>사용자 경로의 검수 요청 알림과 같은 설정 키·같은 문구·같은 기동 검사를 쓴다: 알림이 켜져 있는데 webhook이 비어 있으면 기동을
 * 실패시킨다. 알림 실패는 호출자가 기록하며 저장된 검수 대기 목록에서 운영자가 계속 처리할 수 있다. 계약서 이미지·추출값 같은
 * 개인정보는 Slack에 싣지 않는다.
 */
@Slf4j
@Component("contractOcrSlackReviewNotifier")
public class SlackContractOcrReviewNotifier {

    private final boolean enabled;
    private final String webhookUrl;
    private final String adminBaseUrl;
    private final ContractOcrSlackWebhookClient slackWebhookClient;

    public SlackContractOcrReviewNotifier(
            @Value("${slack.contract.enabled:true}") boolean enabled,
            @Value("${slack.contract.webhook-url:}") String webhookUrl,
            @Value("${admin.web-url:}") String adminBaseUrl,
            ContractOcrSlackWebhookClient slackWebhookClient) {
        if (enabled && !StringUtils.hasText(webhookUrl)) {
            throw new IllegalStateException("Slack 계약서 알림이 활성화되면 SLACK_CONTRACT_WEBHOOK_URL 설정이 필요합니다.");
        }
        this.enabled = enabled;
        this.webhookUrl = webhookUrl;
        this.adminBaseUrl = StringUtils.hasText(adminBaseUrl) ? adminBaseUrl.replaceFirst("/+$", "") : "";
        this.slackWebhookClient = slackWebhookClient;
    }

    public void notifySubmitted(String documentId, int sourceCount) {
        if (!enabled) {
            log.debug("[ContractReview] 검수 요청 Slack 알림 비활성화: documentId={}", documentId);
            return;
        }
        slackWebhookClient.post(webhookUrl, message(documentId, sourceCount));
        log.info("[ContractReview] 검수 요청 Slack 알림 발송: documentId={}", documentId);
    }

    private String message(String documentId, int sourceCount) {
        String base = """
                새 계약서 검수 요청이 도착했습니다.
                documentId: %s
                원본 이미지: %d건
                """.formatted(documentId, sourceCount);
        if (adminBaseUrl.isEmpty()) {
            return (base + "어드민의 계약서 관리 화면에서 검수해 주세요.").strip();
        }
        return (base + "검수하기: %s/contract-documents/%s".formatted(adminBaseUrl, documentId)).strip();
    }
}

package com.landy.core.notification.application.dto;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Builder;

/**
 * 기기 토큰으로 보내는 표시 알림 내용이다. outbox의 payload_json에 그대로 직렬화해 재시도 때 같은 내용을 보낸다.
 *
 * <p>이전 버전이 저장한 payload에는 관리자 이미지 발송용 {@code imageUrl} 키가 남아 있다. 재시도와 롤링 배포 중에도
 * 그 행을 읽을 수 있도록 모르는 키는 무시한다.
 */
@Builder
@JsonIgnoreProperties(ignoreUnknown = true)
public record PushContent(String title, String body, Map<String, String> data) {

    public PushContent {
        data = (data == null) ? Map.of() : data;
    }
}

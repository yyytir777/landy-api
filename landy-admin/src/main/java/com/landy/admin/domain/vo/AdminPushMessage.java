package com.landy.admin.domain.vo;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 기기 토큰으로 보내는 표시 알림 내용이다. notification_outbox의 {@code payload_json} 저장 형식이기도 하다.
 *
 * <p>사용자 경로·배치의 발송기가 관리자가 쓴 payload를, 관리자 발송기가 그쪽이 쓴 payload를 서로 읽으므로 JSON 키
 * ({@code title}, {@code body}, {@code data})와 순서를 사용자 경로의 형식과 같게 둔다. 이전 버전이 저장한 payload에는
 * 관리자 이미지 발송용 {@code imageUrl} 키가 남아 있어 재시도와 롤링 배포 중에도 읽을 수 있도록 모르는 키는 무시한다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AdminPushMessage(String title, String body, Map<String, String> data) {

    public AdminPushMessage {
        data = (data == null) ? Map.of() : data;
    }
}

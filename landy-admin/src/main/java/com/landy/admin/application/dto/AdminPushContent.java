package com.landy.admin.application.dto;

import java.util.Map;

/**
 * 운영자가 토픽 점검 발송에 쓰는 표시 알림 내용이다. 제품 알림 outbox에는 남지 않으며 이미지 URL은 이 점검 발송만 쓴다.
 *
 * <p>요청 본문의 {@code content} 객체를 그대로 받으므로 필드 이름이 HTTP 계약이다.
 */
public record AdminPushContent(String title, String body, Map<String, String> data, String imageUrl) {

    public AdminPushContent {
        data = (data == null) ? Map.of() : data;
    }
}

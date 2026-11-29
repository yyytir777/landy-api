package com.landy.core.rental.alimtalk.application.message;

/** 발송 시점에 확정된 채널·템플릿·본문·강조 제목이다. 미리보기와 실제 발송이 같은 값을 쓴다. */
public record AlimtalkTemplateView(
        String pfId, String templateId, String body, String title, ApprovedAlimtalkSnapshot snapshot) {

    public AlimtalkTemplateView(String pfId, String templateId, String body, String title) {
        this(pfId, templateId, body, title, null);
    }

    public AlimtalkTemplateView(String pfId, String templateId, String body) {
        this(pfId, templateId, body, null, null);
    }
}

package com.landy.core.rental.alimtalk.application.message;

/** 승인된 기본/강조 형태와 같은 공급자 변수로 치환한 부가 표시 문구다. */
public record AlimtalkTemplatePresentation(
        String messageType, String emphasizeType, String subtitle, String extra, String ad) {}

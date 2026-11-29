package com.landy.admin.application.dto;

/** 요청 토큰 목록에서 실패한 위치와 공급자 사유다. */
public record AdminFcmTopicError(Integer index, String reason) {}

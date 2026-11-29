package com.landy.admin.application.dto;

import java.util.List;

/** 관리자 토픽 구독·해제 요청에 대한 공급자의 성공·실패 집계와 토큰별 실패 사유다. */
public record AdminFcmTopicManagementResponse(
        Integer successCount, Integer failureCount, List<AdminFcmTopicError> errors) {}

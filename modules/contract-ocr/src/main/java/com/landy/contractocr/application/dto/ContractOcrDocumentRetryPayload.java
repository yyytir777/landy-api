package com.landy.contractocr.application.dto;

import java.util.UUID;

/**
 * 문서 재시도 멱등 영수증의 payload 해시 입력이다. 관리자 재시도는 사용자 앱 재시도와 같은 scope의 영수증을 쓰므로 해시가 같은
 * JSON({@code {"jobId":"…","documentId":"…"}})에서 나오도록 사용자 경로(core)의 재시도 payload와 구성 요소의 이름·순서를 같게 둔다.
 */
public record ContractOcrDocumentRetryPayload(UUID jobId, UUID documentId) {}

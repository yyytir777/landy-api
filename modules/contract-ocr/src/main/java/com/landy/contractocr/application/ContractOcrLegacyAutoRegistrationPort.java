package com.landy.contractocr.application;

import java.util.UUID;

import com.landy.contractocr.application.dto.ContractOcrRegistrationPayload;

/**
 * 이전 manual worker 결과를 임차인으로 등록하는 출력 포트다. 임차인·건물·호실·납부 이력 생성은 관리자가 사용자 대신 수행하는
 * 업무이므로 landy-admin이 구현한다.
 *
 * <p>구현은 사용자 앱의 계약서 등록과 같은 규칙으로 한 트랜잭션에서 문서를 잠그고, 등록 영수증으로 같은 키·payload를 재생하며,
 * 임차인 생성·문서 결정·영수증 저장·job 집계·결과 알림 적재를 함께 확정한다. 영수증 키는 {@code idempotencyKey} 원문의 해시이고
 * payload 해시는 {@code payload} JSON의 해시다.
 *
 * <p>사용자 경로가 업무 오류로 거절하던 모든 경우는 {@link com.landy.contractocr.global.exception.ContractOcrException}이나
 * {@link com.landy.contractocr.global.exception.ContractOcrRegistrationRejectedException}(거절한 오류 코드의 상수 이름)으로
 * 알린다. 그 밖의 실패(저장소 장애, 잠금 충돌, 제약 위반 등)는 그대로 던져 action outbox가 재시도하게 한다.
 */
public interface ContractOcrLegacyAutoRegistrationPort {

    void register(
            Long userId, UUID jobId, UUID documentId, String idempotencyKey, ContractOcrRegistrationPayload payload);
}

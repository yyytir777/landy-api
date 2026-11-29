package com.landy.admin.presentation;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.application.ContractOcrRecoveryService;

/** 저장소 작업 실패 시 관리자가 명시적으로 재처리를 시작한다. 요청 하나의 처리량은 제한한다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/admin/contract-uploads")
public class AdminContractUploadRecoveryController {

    private final ContractOcrRecoveryService contractOcrRecoveryService;

    @PostMapping("/storage-retries")
    public ResponseEntity<Map<String, Integer>> retryStorage() {
        // 이전 worker 실행의 보존 확정·자동 등록을 먼저 회수한 뒤 사용자·관리자 보존·삭제와 결과 알림을 회수한다.
        // 외부 저장소에서 실패한 항목도 포함한 시도 건수다. 처리 완료/성공 건수를 뜻하지 않는다.
        int attemptedRecoveries = contractOcrRecoveryService.recoverLegacyPending(100);
        Map<String, Integer> recoverySummary = Map.of("attempted", attemptedRecoveries);
        return ResponseEntity.ok(recoverySummary);
    }
}

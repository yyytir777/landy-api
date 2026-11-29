package com.landy.contractocr.implementation;

import org.springframework.stereotype.Component;

/** 회수 한 번의 입력 크기와 최대 반복 횟수를 사용자 경로와 같은 값으로 제한한다. */
@Component
public class ContractOcrRecoveryPolicy {

    /** 회수 묶음을 1~100건으로 제한하고 최대 10회만 반복하게 해 시작 이벤트나 관리 요청의 점유를 제한한다. */
    public int roundsFor(int batchSize) {
        if (batchSize < 1 || batchSize > 100) {
            throw new IllegalArgumentException("회수 크기는 1 이상 100 이하여야 합니다.");
        }
        return 10;
    }
}

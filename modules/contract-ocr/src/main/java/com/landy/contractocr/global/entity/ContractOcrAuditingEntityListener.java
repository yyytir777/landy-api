package com.landy.contractocr.global.entity;

import java.time.Clock;
import java.time.LocalDateTime;

import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;

import org.springframework.beans.factory.annotation.Qualifier;

import lombok.RequiredArgsConstructor;

import com.landy.contractocr.global.config.ContractOcrClockConfig;

/**
 * contract-ocr 엔티티의 생성·갱신 시각을 contract-ocr Clock으로 채우는 JPA 생명주기 리스너다.
 *
 * <p>core가 Spring Data auditing({@code @EnableJpaAuditing})을 선언하므로 contract-ocr는 같은 설정을 다시 선언하지 않고 JPA
 * 콜백만 쓴다. Hibernate가 Spring 빈 컨테이너로 리스너를 만들어 {@code contractOcrClock}을 주입한다. 시각 의미는 core 감사와
 * 같다: 처음 저장할 때 생성·갱신 시각을, 변경을 반영할 때 갱신 시각을 둔다. JPQL 벌크 UPDATE는 콜백을 거치지 않으므로 호출하는
 * 쪽이 갱신 시각을 쓴다.
 */
@RequiredArgsConstructor
public class ContractOcrAuditingEntityListener {

    @Qualifier(ContractOcrClockConfig.CONTRACT_OCR_CLOCK) private final Clock clock;

    @PrePersist
    void touchForPersist(Object target) {
        if (target instanceof ContractOcrAuditable auditable) {
            auditable.auditPersist(LocalDateTime.now(clock));
        }
    }

    @PreUpdate
    void touchForUpdate(Object target) {
        if (target instanceof ContractOcrAuditable auditable) {
            auditable.auditUpdate(LocalDateTime.now(clock));
        }
    }
}

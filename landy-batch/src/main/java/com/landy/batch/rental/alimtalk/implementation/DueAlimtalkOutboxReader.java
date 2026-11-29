package com.landy.batch.rental.alimtalk.implementation;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.batch.rental.alimtalk.infra.batch.persistence.DueAlimtalkOutboxRepository;
import com.landy.core.rental.alimtalk.domain.entity.AlimtalkOutboxEvent;

/** 처리하며 줄어드는 READY 목록을 ID cursor로 읽어 건너뛰는 항목이 없도록 한다. */
@Component
@RequiredArgsConstructor
public class DueAlimtalkOutboxReader {

    private final DueAlimtalkOutboxRepository dueAlimtalkOutboxRepository;

    /** 처리 중 줄어드는 READY 목록을 마지막 처리 ID 이후부터 읽어 offset 이동에 따른 누락을 피한다. 조회 크기는 양수여야 한다. */
    public List<AlimtalkOutboxEvent> readAfter(LocalDate targetDate, long afterId, int size) {
        if (size < 1) {
            throw new IllegalArgumentException("알림톡 발송 조회 크기는 1 이상이어야 합니다.");
        }
        return dueAlimtalkOutboxRepository.findReadyDueAfter(targetDate, afterId, PageRequest.of(0, size));
    }
}

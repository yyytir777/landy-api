package com.landy.batch.rental.alimtalk.application;

import java.time.LocalDate;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.batch.rental.alimtalk.application.dto.DueAlimtalkGenerationResult;
import com.landy.batch.rental.alimtalk.application.dto.PreparedDueAlimtalkUser;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkAppender;
import com.landy.batch.rental.alimtalk.implementation.DueAlimtalkReader;

/** 후보 준비·저장 자격 재확인·임차인별 실패 격리를 조립한다. 발송은 후속 Step이 맡는다. */
@Service
@RequiredArgsConstructor
public class DueAlimtalkGenerator {

    private final DueAlimtalkReader dueAlimtalkReader;
    private final DueAlimtalkAppender dueAlimtalkAppender;

    /** 기준일의 발송 자격과 청구·기존 이력을 읽어 임대인별 납부일 알림톡 후보 및 준비 실패를 반환한다. */
    public PreparedDueAlimtalkUser prepareForUser(Long userId, LocalDate targetDate) {
        return dueAlimtalkReader.prepareForUser(userId, targetDate);
    }
    /**
     * 준비 단계가 확정한 후보를 임차인별 트랜잭션으로 저장한다. 준비에서 읽은 청구·설정은 다시 읽지 않는다. 제출 시점에
     * 한 번 더 조립하고, 그사이 자격을 잃은 건은 발송 Step이 걸러내기 때문이다. 다만 마감을 넘긴 뒤 이력만 쌓이지
     * 않도록 발송 자격이 사용자 단위로 사라졌는지는 한 번 확인한다. 한 건의 저장 실패는 다른 임차인의 저장을 취소하지
     * 않는다. 저장된 READY는 이후 Step이 조회하므로 생성과 발송 사이에 프로세스가 종료돼도 같은 날짜 Job 재시작에서
     * 이어서 제출한다.
     */
    public DueAlimtalkGenerationResult createPrepared(PreparedDueAlimtalkUser prepared) {
        return dueAlimtalkAppender.appendPrepared(prepared);
    }
}

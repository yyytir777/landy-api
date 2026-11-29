package com.landy.batch.subscription.implementation;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import com.landy.batch.subscription.infra.batch.persistence.SubscriptionReconciliationTargetRepository;

@Component
@RequiredArgsConstructor
public class SubscriptionReconciliationTargetReader {

    private final SubscriptionReconciliationTargetRepository subscriptionReconciliationTargetRepository;

    /** 각 우선순위에 처리량을 예약해 장애 queue가 커져도 NONE·오래된 만료 계정을 계속 확인한다. */
    @Transactional(readOnly = true)
    public List<Long> readCandidates(Instant now, int limit) {
        if (limit < 4)
            throw new IllegalArgumentException("subscription.reconciliation.max-users-per-run은 4 이상이어야 합니다.");
        List<Long> excluded = new ArrayList<>(List.of(-1L));
        int laneSize = limit / 4;
        PageRequest page = PageRequest.of(0, laneSize);
        Instant recentExpirySince = now.minus(24, ChronoUnit.HOURS);
        List<Long> grace = subscriptionReconciliationTargetRepository.findGraceReady(
                now,
                now.plus(7, ChronoUnit.MINUTES),
                recentExpirySince,
                List.copyOf(excluded),
                PageRequest.of(0, laneSize + limit % 4));
        excluded.addAll(grace);
        List<Long> ready = subscriptionReconciliationTargetRepository.findReady(now, List.copyOf(excluded), page);
        excluded.addAll(ready);
        List<Long> recent = subscriptionReconciliationTargetRepository.findRecent(
                now, now.minus(15, ChronoUnit.MINUTES), recentExpirySince, List.copyOf(excluded), page);
        excluded.addAll(recent);
        List<Long> sweep = subscriptionReconciliationTargetRepository.findSweep(
                now, now.minus(24, ChronoUnit.HOURS), List.copyOf(excluded), page);
        // 각 라운드의 첫 자리는 grace에 주되 복구 요청과 일반 순환에도 처리 기회를 준다.
        List<List<Long>> lanes = List.of(
                new ArrayList<>(grace), new ArrayList<>(ready), new ArrayList<>(recent), new ArrayList<>(sweep));
        excluded.addAll(sweep);
        int remainingBudget = limit - new LinkedHashSet<>(excluded).size() + 1;
        // 한 lane이 비어 있으면 남는 quota를 실제 backlog가 있는 lane에 돌린다. 별도 offset 없이 이미 고른 user만
        // 제외하므로 상태 갱신으로 뒤 사용자를 건너뛰지 않고 전체 provider 호출 상한도 지킨다.
        for (int laneIndex = 0; laneIndex < lanes.size() && remainingBudget > 0; laneIndex++) {
            List<Long> lane = lanes.get(laneIndex);
            int originalQuota = laneSize + (laneIndex == 0 ? limit % 4 : 0);
            if (lane.size() < originalQuota) continue;
            PageRequest remainder = PageRequest.of(0, remainingBudget);
            List<Long> extra = switch (laneIndex) {
                case 0 ->
                    subscriptionReconciliationTargetRepository.findGraceReady(
                            now, now.plus(7, ChronoUnit.MINUTES), recentExpirySince, List.copyOf(excluded), remainder);
                case 1 -> subscriptionReconciliationTargetRepository.findReady(now, List.copyOf(excluded), remainder);
                case 2 ->
                    subscriptionReconciliationTargetRepository.findRecent(
                            now,
                            now.minus(15, ChronoUnit.MINUTES),
                            recentExpirySince,
                            List.copyOf(excluded),
                            remainder);
                default ->
                    subscriptionReconciliationTargetRepository.findSweep(
                            now, now.minus(24, ChronoUnit.HOURS), List.copyOf(excluded), remainder);
            };
            lane.addAll(extra);
            excluded.addAll(extra);
            remainingBudget = limit - new LinkedHashSet<>(excluded).size() + 1;
        }
        LinkedHashSet<Long> candidates = new LinkedHashSet<>();
        for (int index = 0; index < limit; index++) {
            for (List<Long> lane : lanes) {
                if (index < lane.size()) candidates.add(lane.get(index));
            }
        }
        return List.copyOf(candidates);
    }
}

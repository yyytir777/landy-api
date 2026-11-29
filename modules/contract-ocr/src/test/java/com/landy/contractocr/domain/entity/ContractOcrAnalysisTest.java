package com.landy.contractocr.domain.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.landy.contractocr.domain.type.ContractOcrAnalysisState;

class ContractOcrAnalysisTest {

    private static final Instant NOW = Instant.parse("2026-09-29T00:00:00Z");

    @Test
    void 같은_invocation만_재진입하고_다른_유료_실행은_차단한다() {
        var analysis = queued();
        assertThat(analysis.claim("first", NOW)).isTrue();
        assertThat(analysis.claim("first", NOW.plusSeconds(1))).isTrue();
        assertThat(analysis.claim("duplicate", NOW.plusSeconds(1))).isFalse();
    }

    @Test
    void 마감시각에는_조회가_timeout을_반환하고_claim과_늦은_성공을_거부한다() {
        var analysis = queued();
        analysis.claim("first", NOW);
        assertThat(analysis.effectiveStatus(NOW.plusSeconds(300))).isEqualTo(ContractOcrAnalysisState.TIMED_OUT);
        assertThat(analysis.claim("first", NOW.plusSeconds(300))).isFalse();
        analysis.complete("first", "result", NOW.plusSeconds(300));
        assertThat(analysis.getResultJson()).isNull();
    }

    @Test
    void 다른_invocation과_완료_뒤_실패는_성공결과를_덮어쓰지_못한다() {
        var analysis = queued();
        analysis.claim("first", NOW);
        analysis.complete("other", "wrong", NOW.plusSeconds(1));
        assertThat(analysis.getResultJson()).isNull();
        analysis.complete("first", "accepted", NOW.plusSeconds(2));
        analysis.fail("first", "LATE_FAILURE", NOW.plusSeconds(3));
        analysis.complete("first", "overwrite", NOW.plusSeconds(4));
        assertThat(analysis.getResultJson()).isEqualTo("accepted");
        assertThat(analysis.getStatus()).isEqualTo(ContractOcrAnalysisState.SUCCEEDED);
    }

    @Test
    void invoke응답이_유실되어도_이미_claim한_실행을_실패로_덮어쓰지_않는다() {
        var analysis = queued();
        analysis.claim("first", NOW);
        analysis.failDispatch(NOW.plusSeconds(1));
        assertThat(analysis.getStatus()).isEqualTo(ContractOcrAnalysisState.PROCESSING);
    }

    @Test
    void 제출실패한_요청의_늦은_Lambda는_실행을_시작하지_못한다() {
        var analysis = queued();
        analysis.failDispatch(NOW);
        assertThat(analysis.claim("late", NOW.plusSeconds(1))).isFalse();
        assertThat(analysis.getStatus()).isEqualTo(ContractOcrAnalysisState.FAILED);
    }

    private ContractOcrAnalysis queued() {
        return ContractOcrAnalysis.queued(
                UUID.randomUUID(), UUID.randomUUID(), 1L, 2L, "{}", NOW, NOW.plusSeconds(300));
    }
}

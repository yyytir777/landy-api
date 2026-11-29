package com.landy.batch.rental.alimtalk.implementation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.LocalDate;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landy.batch.rental.alimtalk.application.DueAlimtalkOutboxDispatcher;
import com.landy.batch.rental.alimtalk.infra.batch.persistence.DueAlimtalkOutboxRepository;

class DueAlimtalkOutboxReaderTest {

    private final DueAlimtalkOutboxRepository repository = mock(DueAlimtalkOutboxRepository.class);
    private final DueAlimtalkOutboxReader reader = new DueAlimtalkOutboxReader(repository);

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsInvalidBatchSizeBeforeReadingOrDispatching(int size) {
        DueAlimtalkCandidateDispatcher candidateDispatcher = mock(DueAlimtalkCandidateDispatcher.class);
        DueAlimtalkOutboxDispatcher service = new DueAlimtalkOutboxDispatcher(reader, candidateDispatcher);

        assertThatThrownBy(() -> service.dispatchReadyUntilDrained(LocalDate.of(2026, 9, 29), size))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("알림톡 발송 조회 크기는 1 이상이어야 합니다.");
        verifyNoInteractions(repository, candidateDispatcher);
    }
}

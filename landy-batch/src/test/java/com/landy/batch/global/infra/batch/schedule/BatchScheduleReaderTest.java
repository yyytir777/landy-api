package com.landy.batch.global.infra.batch.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import com.landy.batch.global.domain.batch.BatchScheduleKey;
import com.landy.batch.global.infra.batch.persistence.BatchSchedule;
import com.landy.batch.global.infra.batch.persistence.BatchScheduleRepository;

/**
 * 롤링 배포 중 구버전 인스턴스가 모르는 스케줄 키를 만나는 상황을 다룬다.
 *
 * <p>새 버전이 마이그레이션을 먼저 적용하므로 구버전은 자기 enum에 없는 행을 보게 된다. 전체를 읽으면 그 한 행의 enum
 * 변환 실패로 조회가 통째로 죽고, 어드민이 지정한 시각과 꺼둔 배치가 모두 코드 기본값으로 되돌아간다. 그래서 모르는
 * 키는 DB에서 걸러 낸다.
 *
 * <p>이 조건을 DB로 재현하지는 못한다. 운영 스키마(V47)의 {@code schedule_key}는 {@code VARCHAR(255)}지만, H2
 * 테스트 스키마는 엔티티에서 생성되어 현재 enum 값만 허용하는 CHECK가 붙어 애초에 그런 행을 넣을 수 없다. 그래서
 * 읽기 경로가 실제로 "아는 키만" 요청하는지를 확인한다.
 */
@ExtendWith(MockitoExtension.class)
class BatchScheduleReaderTest {

    @Mock
    private BatchScheduleRepository scheduleRepository;

    @InjectMocks
    private BatchScheduleReader batchScheduleReader;

    @Test
    @DisplayName("이 버전이 아는 키만 조회해 모르는 행이 전체 읽기를 깨뜨리지 못하게 한다")
    void readsOnlyKnownScheduleKeys() {
        given(scheduleRepository.findAllByScheduleKeyInOrderByScheduleKeyAsc(anyList()))
                .willReturn(List.of());

        batchScheduleReader.readAll();

        ArgumentCaptor<List<BatchScheduleKey>> keysCaptor = ArgumentCaptor.captor();
        verify(scheduleRepository).findAllByScheduleKeyInOrderByScheduleKeyAsc(keysCaptor.capture());
        assertThat(keysCaptor.getValue()).containsExactlyInAnyOrder(BatchScheduleKey.values());
    }

    @Test
    @DisplayName("저장된 값이 코드 기본값을 덮어쓴다")
    void storedScheduleOverridesCodeDefault() {
        given(scheduleRepository.findAllByScheduleKeyInOrderByScheduleKeyAsc(anyList()))
                .willReturn(List.of(storedSchedule(BatchScheduleKey.DUE_ALIMTALK, "0 30 9 * * *", false)));

        var snapshots = batchScheduleReader.readAll().orElseThrow();

        assertThat(snapshots.get(BatchScheduleKey.DUE_ALIMTALK).cronExpression())
                .isEqualTo("0 30 9 * * *");
        assertThat(snapshots.get(BatchScheduleKey.DUE_ALIMTALK).enabled()).isFalse();
    }

    @Test
    @DisplayName("행이 없는 키는 코드 기본값으로 채워 trigger가 사라지지 않게 한다")
    void missingRowFallsBackToCodeDefault() {
        given(scheduleRepository.findAllByScheduleKeyInOrderByScheduleKeyAsc(anyList()))
                .willReturn(List.of());

        var snapshots = batchScheduleReader.readAll().orElseThrow();

        assertThat(snapshots).containsOnlyKeys(BatchScheduleKey.values());
        assertThat(snapshots.get(BatchScheduleKey.DUE_ALIMTALK).cronExpression())
                .isEqualTo(BatchScheduleKey.DUE_ALIMTALK.getDefaultCronExpression());
        assertThat(snapshots.get(BatchScheduleKey.DUE_ALIMTALK).enabled()).isTrue();
    }

    @Test
    @DisplayName("조회 실패는 성공한 빈 DB와 구별해 기존 예약을 유지할 수 있게 한다")
    void repositoryFailureIsDistinguishedFromMissingRows() {
        willThrow(new IllegalStateException("db down"))
                .given(scheduleRepository)
                .findAllByScheduleKeyInOrderByScheduleKeyAsc(anyList());

        var snapshots = batchScheduleReader.readAll();

        assertThat(snapshots).isEmpty();
    }

    /** 실행기 매핑은 행을 만들지 않으므로 생성 API가 없다. 저장소가 돌려줄 행만 반사로 채운다. */
    private BatchSchedule storedSchedule(BatchScheduleKey key, String cronExpression, boolean enabled) {
        BatchSchedule schedule = BeanUtils.instantiateClass(BatchSchedule.class);
        ReflectionTestUtils.setField(schedule, "scheduleKey", key);
        ReflectionTestUtils.setField(schedule, "cronExpression", cronExpression);
        ReflectionTestUtils.setField(schedule, "enabled", enabled);
        return schedule;
    }
}

package com.landy.core.rental.room.infra.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import com.landy.core.fixture.RoomMemoFixture;
import com.landy.core.rental.room.domain.entity.RoomMemo;
import com.landy.core.support.CoreJpaTest;

@CoreJpaTest
@Transactional
class RoomMemoRepositoryTest {

    private static final Long ROOM_ID = 10L;
    private static final LocalDateTime PINNED_AT = LocalDateTime.of(2026, 7, 10, 12, 0);
    private static final LocalDateTime OLDER_CREATED_AT = LocalDateTime.of(2026, 7, 8, 12, 0);
    private static final LocalDateTime NEWER_CREATED_AT = LocalDateTime.of(2026, 7, 9, 12, 0);

    @Autowired
    private RoomMemoRepository roomMemoRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    private RoomMemo lowerIdPinned;
    private RoomMemo higherIdPinned;
    private RoomMemo olderUnpinned;
    private RoomMemo newerUnpinned;

    @BeforeEach
    void setUp() {
        lowerIdPinned = saveMemo(PINNED_AT, NEWER_CREATED_AT, null);
        higherIdPinned = saveMemo(PINNED_AT, OLDER_CREATED_AT, null);
        newerUnpinned = saveMemo(null, NEWER_CREATED_AT, null);
        olderUnpinned = saveMemo(null, OLDER_CREATED_AT, null);
        saveMemo(LocalDateTime.of(2026, 7, 11, 12, 0), LocalDateTime.of(2026, 7, 11, 12, 0), LocalDateTime.now());
        roomMemoRepository.save(RoomMemoFixture.builder()
                .roomId(99L)
                .createdAt(LocalDateTime.of(2026, 7, 12, 12, 0))
                .build());
        roomMemoRepository.flush();
        updateCreatedAt(lowerIdPinned, NEWER_CREATED_AT);
        updateCreatedAt(higherIdPinned, OLDER_CREATED_AT);
        updateCreatedAt(newerUnpinned, NEWER_CREATED_AT);
        updateCreatedAt(olderUnpinned, OLDER_CREATED_AT);
        entityManager.clear();
    }

    @Test
    @DisplayName("활성 메모는 최근 고정순과 최신 작성순으로 정렬하고 같은 시각은 ID로 고정한다")
    void findSliceOrdersByPinnedStateTimestampAndId() {
        Slice<RoomMemo> page = roomMemoRepository.findSliceByRoomIdAndDeletedAtIsNull(ROOM_ID, PageRequest.of(0, 10));

        assertThat(page.getContent())
                .extracting(RoomMemo::getRoomMemoId)
                .containsExactly(
                        higherIdPinned.getRoomMemoId(),
                        lowerIdPinned.getRoomMemoId(),
                        newerUnpinned.getRoomMemoId(),
                        olderUnpinned.getRoomMemoId());
        assertThat(page.hasNext()).isFalse();
    }

    private RoomMemo saveMemo(LocalDateTime pinnedAt, LocalDateTime createdAt, LocalDateTime deletedAt) {
        return roomMemoRepository.save(RoomMemoFixture.builder()
                .roomId(ROOM_ID)
                .pinnedAt(pinnedAt)
                .createdAt(createdAt)
                .deletedAt(deletedAt)
                .build());
    }

    private void updateCreatedAt(RoomMemo memo, LocalDateTime createdAt) {
        jdbcTemplate.update(
                "update room_memos set created_at = ? where room_memo_id = ?", createdAt, memo.getRoomMemoId());
    }
}

package com.landy.core.fixture;

import java.time.LocalDateTime;

import com.landy.core.rental.room.domain.entity.Room;

public final class RoomFixture {

    private RoomFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long roomId;
        private Long userId = 1L;
        private Long propertyId = 1L;
        private String name = "101";
        private LocalDateTime createdAt;
        private LocalDateTime deletedAt;

        private Builder() {}

        public Builder roomId(Long roomId) {
            this.roomId = roomId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder propertyId(Long propertyId) {
            this.propertyId = propertyId;
            return this;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder createdAt(LocalDateTime createdAt) {
            this.createdAt = createdAt;
            return this;
        }

        public Builder deletedAt(LocalDateTime deletedAt) {
            this.deletedAt = deletedAt;
            return this;
        }

        public Room build() {
            Room room = Room.builder()
                    .userId(userId)
                    .propertyId(propertyId)
                    .name(name)
                    .build();
            FixtureReflectionSupport.setField(room, "roomId", roomId);
            FixtureReflectionSupport.setBaseFields(room, createdAt, null, deletedAt);
            return room;
        }
    }
}

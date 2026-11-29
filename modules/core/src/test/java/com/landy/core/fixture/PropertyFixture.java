package com.landy.core.fixture;

import java.time.LocalDateTime;

import com.landy.core.rental.property.domain.entity.Property;

public final class PropertyFixture {

    private PropertyFixture() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Long propertyId;
        private Long userId = 1L;
        private String name = "내 건물";
        private String address;
        private LocalDateTime createdAt;
        private LocalDateTime deletedAt;

        private Builder() {}

        public Builder propertyId(Long propertyId) {
            this.propertyId = propertyId;
            return this;
        }

        public Builder userId(Long userId) {
            this.userId = userId;
            return this;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder address(String address) {
            this.address = address;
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

        public Property build() {
            Property property = Property.builder()
                    .userId(userId)
                    .name(name)
                    .address(address)
                    .build();
            FixtureReflectionSupport.setField(property, "propertyId", propertyId);
            FixtureReflectionSupport.setBaseFields(property, createdAt, null, deletedAt);
            return property;
        }
    }
}

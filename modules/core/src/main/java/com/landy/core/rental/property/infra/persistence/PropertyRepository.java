package com.landy.core.rental.property.infra.persistence;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.landy.core.rental.property.domain.entity.Property;

@Repository
public interface PropertyRepository extends JpaRepository<Property, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Property p where p.propertyId = :propertyId")
    Optional<Property> findByIdForUpdate(Long propertyId);

    List<Property> findAllByUserIdAndDeletedAtIsNullOrderByNameAsc(Long userId);

    Optional<Property> findByPropertyIdAndDeletedAtIsNull(Long propertyId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Property p where p.propertyId = :propertyId and p.deletedAt is null")
    Optional<Property> findActiveByPropertyIdForUpdate(@Param("propertyId") Long propertyId);

    List<Property> findAllByPropertyIdInAndDeletedAtIsNull(Collection<Long> propertyIds);

    Optional<Property> findFirstByUserIdAndDeletedAtIsNullOrderByPropertyIdAsc(Long userId);

    boolean existsByUserIdAndDeletedAtIsNull(Long userId);

    boolean existsByUserIdAndPropertyIdNotAndDeletedAtIsNull(Long userId, Long propertyId);

    @Modifying
    @Query("""
            update Property p set p.latitude = :latitude, p.longitude = :longitude, p.updatedAt = :now
            where p.propertyId = :propertyId and p.deletedAt is null and p.address = :address
              and p.latitude is null and p.longitude is null
            """)
    int updateCoordinatesIfAddressMatches(
            Long propertyId, String address, double latitude, double longitude, LocalDateTime now);
}

package com.landy.core.maintenance.infra.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.landy.core.maintenance.domain.entity.MaintenanceQuote;

public interface MaintenanceQuoteRepository extends JpaRepository<MaintenanceQuote, Long> {

    Optional<MaintenanceQuote> findByQuoteIdAndDeletedAtIsNull(Long quoteId);

    List<MaintenanceQuote> findByRequestIdAndDeletedAtIsNullOrderByQuoteIdAsc(Long requestId);

    List<MaintenanceQuote> findByRequestIdInAndDeletedAtIsNullOrderByQuoteIdAsc(Collection<Long> requestIds);
}

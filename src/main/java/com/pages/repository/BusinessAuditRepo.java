
package com.pages.repository;

import com.pages.audit.BusinessAuditEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface BusinessAuditRepo
        extends JpaRepository<BusinessAuditEvent, Long> {

    /**
     * Retrieves the history of one business record,
     * newest events first.
     */
    Page<BusinessAuditEvent>
    findByAggregateTypeAndAggregateIdOrderByCreatedAtDescIdDesc(
            String aggregateType,
            String aggregateId,
            Pageable pageable
    );

    /**
     * Checks whether a payment provider event has
     * already been recorded.
     */
    boolean existsByProviderAndProviderEventId(
            String provider,
            String providerEventId
    );
}


package com.pages.audit;

import com.pages.dto.BusinessAuditEventResponse;
import com.pages.repository.BusinessAuditRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Locale;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BusinessAuditQueryService {

    private final BusinessAuditRepo auditRepository;

    /**
     * Retrieves paginated business audit history.
     * This query is intended for administrators only.
     */
    public Page<BusinessAuditEventResponse> getHistory(
            String aggregateType,
            String aggregateId,
            Pageable pageable
    ) {

        validate(aggregateType, aggregateId, pageable);

        String normalizedType = aggregateType
                .trim()
                .toUpperCase(Locale.ROOT);

        String normalizedId = aggregateId.trim();

        int pageSize = Math.min(pageable.getPageSize(), 100);

        Pageable safePageable = PageRequest.of(
                pageable.getPageNumber(),
                pageSize,
                pageable.getSort()
        );

        return auditRepository
                .findByAggregateTypeAndAggregateIdOrderByCreatedAtDescIdDesc(
                        normalizedType,
                        normalizedId,
                        safePageable
                )
                .map(BusinessAuditEventResponse::from);
    }

    private void validate(
            String aggregateType,
            String aggregateId,
            Pageable pageable
    ) {

        if (!StringUtils.hasText(aggregateType)) {
            throw new IllegalArgumentException(
                    "Audit aggregate type is required."
            );
        }

        if (!StringUtils.hasText(aggregateId)) {
            throw new IllegalArgumentException(
                    "Audit aggregate ID is required."
            );
        }

        if (aggregateType.length() > 60) {
            throw new IllegalArgumentException(
                    "Audit aggregate type cannot exceed 60 characters."
            );
        }

        if (aggregateId.length() > 128) {
            throw new IllegalArgumentException(
                    "Audit aggregate ID cannot exceed 128 characters."
            );
        }

        if (pageable == null || pageable.isUnpaged()) {
            throw new IllegalArgumentException(
                    "A paginated audit history request is required."
            );
        }

        if (pageable.getPageNumber() < 0) {
            throw new IllegalArgumentException(
                    "Page number cannot be negative."
            );
        }
    }
}

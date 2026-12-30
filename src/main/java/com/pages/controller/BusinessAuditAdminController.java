
package com.pages.controller;

import com.pages.audit.BusinessAuditQueryService;
import com.pages.dto.BusinessAuditEventResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/audit")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_ADMIN')")
public class BusinessAuditAdminController {

    private final BusinessAuditQueryService auditQueryService;

    /**
     * Retrieves the audit history of a business entity.
     *
     * Examples:
     * GET /api/admin/audit/ORDER/ORD-123?page=0&size=20
     * GET /api/admin/audit/PAYMENT/5821?page=0&size=20
     */
    @GetMapping("/{aggregateType}/{aggregateId}")
    public ResponseEntity<Page<BusinessAuditEventResponse>> getHistory(
            @PathVariable String aggregateType,
            @PathVariable String aggregateId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {

        if (page < 0) {
            throw new IllegalArgumentException(
                    "Page number cannot be negative."
            );
        }

        if (size < 1 || size > 100) {
            throw new IllegalArgumentException(
                    "Page size must be between 1 and 100."
            );
        }

        Pageable pageable = PageRequest.of(
                page,
                size,
                Sort.by(
                        Sort.Order.desc("createdAt"),
                        Sort.Order.desc("id")
                )
        );

        return ResponseEntity.ok(
                auditQueryService.getHistory(
                        aggregateType,
                        aggregateId,
                        pageable
                )
        );
    }
}

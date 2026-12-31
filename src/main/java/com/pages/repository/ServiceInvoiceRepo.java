
package com.pages.repository;

import com.pages.model.ServiceInvoice;
import com.pages.enums.AccountingExportStatus;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ServiceInvoiceRepo
        extends JpaRepository<ServiceInvoice, Long> {

    Optional<ServiceInvoice> findByServiceChargeId(Long serviceChargeId);

    Optional<ServiceInvoice> findByIdAndServiceChargeBuyerId(
            Long invoiceId,
            Long buyerId
    );

    Page<ServiceInvoice> findAllByServiceChargeBuyerIdAndIssueDateBetween(
            Long buyerId,
            LocalDate startDate,
            LocalDate endDate,
            Pageable pageable
    );
    List<ServiceInvoice> findByAccountingStatusAndIssueDateBetween(
            AccountingExportStatus status,
            LocalDate start,
            LocalDate end
    );

    List<ServiceInvoice> findAllByIssueDateBetweenOrderByIssueDateAscIdAsc(
            LocalDate startDate,
            LocalDate endDate
    );

    Page<ServiceInvoice> findAllByIssueDateBetween(
            LocalDate startDate,
            LocalDate endDate,
            Pageable pageable
    );

    @Query("""
        SELECT i FROM ServiceInvoice i
        WHERE i.id IN :ids
        AND i.accountingStatus = :status
        """)
    List<ServiceInvoice> findInvoicesForExport(
            @Param("ids") List<Long> ids,
            @Param("status") AccountingExportStatus status
    );
}

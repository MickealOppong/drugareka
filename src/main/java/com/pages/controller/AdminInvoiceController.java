
package com.pages.controller;

import com.pages.dto.InvoicePageResponse;
import com.pages.model.ServiceInvoice;
import com.pages.service.InvoiceExportService;
import com.pages.service.InvoicePdfService;
import com.pages.service.InvoiceService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/admin/invoices")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_ADMIN')")
public class AdminInvoiceController {

    private final InvoiceService invoiceService;
    private final InvoicePdfService invoicePdfService;
    private final InvoiceExportService invoiceExportService;

    public record InvoiceExportRequest(List<Long> invoiceIds) {}

    @GetMapping
    public ResponseEntity<InvoicePageResponse> getInvoices(
            @RequestParam
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate startDate,

            @RequestParam
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate endDate,

            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {

       return ResponseEntity.ok(invoiceService.getInvoices(startDate,endDate,page,size));

    }

    @GetMapping("/{invoiceId}/pdf")
    public ResponseEntity<byte[]> downloadInvoice(
            @PathVariable Long invoiceId
    ) {

        ServiceInvoice invoice =
                invoiceService.getInvoice(invoiceId);

        byte[] pdf =
                invoicePdfService.generatePdf(invoice.getId());

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\""
                                + invoice.getInvoiceNumber()
                                + ".pdf\""
                )
                .body(pdf);
    }

    @PostMapping("/export/csv")
    public ResponseEntity<ByteArrayResource> exportCsv(
            @RequestBody InvoiceExportRequest request
    ) {

        validateRequest(request);

        byte[] file =
                invoiceExportService.exportCsv(
                        request.invoiceIds()
                );

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv"))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"kasawa-invoices.csv\""
                )
                .body(new ByteArrayResource(file));
    }

    @PostMapping("/export/excel")
    public ResponseEntity<ByteArrayResource> exportExcel(
            @RequestBody InvoiceExportRequest request
    ) {

        validateRequest(request);

        byte[] file =
                invoiceExportService.exportExcel(
                        request.invoiceIds()
                );

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                ))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"kasawa-invoices.xlsx\""
                )
                .body(new ByteArrayResource(file));
    }

    private void validateRequest(InvoiceExportRequest request) {

        if (request == null
                || request.invoiceIds() == null
                || request.invoiceIds().isEmpty()) {

            throw new IllegalArgumentException(
                    "Select at least one invoice to export."
            );
        }

        if (request.invoiceIds().stream().anyMatch(
                id -> id == null || id <= 0
        )) {

            throw new IllegalArgumentException(
                    "Invalid invoice ID."
            );
        }

        if (request.invoiceIds().stream().distinct().count()
                != request.invoiceIds().size()) {

            throw new IllegalArgumentException(
                    "Duplicate invoice IDs are not allowed."
            );
        }
    }
}

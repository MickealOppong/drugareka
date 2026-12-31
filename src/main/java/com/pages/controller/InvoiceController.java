
package com.pages.controller;

import com.pages.dto.InvoicePageResponse;
import com.pages.dto.ServiceInvoiceResponse;
import com.pages.service.InvoicePdfService;
import com.pages.service.InvoiceService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/invoices")
@RequiredArgsConstructor
public class InvoiceController {

    private final InvoiceService invoiceService;
    private final InvoicePdfService invoicePdfService;

    /**
     * Returns the authenticated customer's invoices.
     */
    @GetMapping
    public ResponseEntity<InvoicePageResponse> getCustomerInvoices(
            @AuthenticationPrincipal Jwt jwt,

            @RequestParam
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate startDate,

            @RequestParam
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate endDate,

            @RequestParam(defaultValue = "0") int page,

            @RequestParam(defaultValue = "20") int size
    ) {

        InvoicePageResponse response =
                invoiceService.getCustomerInvoices(
                        jwt,
                        startDate,
                        endDate,
                        page,
                        size
                );

        return ResponseEntity.ok(response);
    }

    /**
     * Previews or downloads an invoice PDF belonging
     * to the authenticated customer.
     *
     * download=false -> inline PDF preview
     * download=true  -> PDF file download
     */
    @GetMapping("/{invoiceId}/pdf")
    public ResponseEntity<byte[]> getInvoicePdf(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable Long invoiceId,
            @RequestParam(defaultValue = "false") boolean download
    ) {

        ServiceInvoiceResponse invoice =
                invoiceService.getCustomerInvoice(jwt, invoiceId);

        byte[] pdf = invoicePdfService.generatePdf(invoice.getId());

        String disposition = download ? "attachment" : "inline";

        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        disposition + "; filename=\"" +
                                invoice.getInvoiceNumber() + ".pdf\""
                )
                .body(pdf);
    }
}

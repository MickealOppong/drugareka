package com.pages.dto;

import com.pages.enums.AccountingExportStatus;
import com.pages.enums.InvoiceStatus;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
@Builder
@Data
public class ServiceInvoiceResponse {

    private Long id;
    private String invoiceNumber;
    private LocalDate issueDate;
    private LocalDate serviceDate;

    private String orderNumber;

    private String sellerName;
    private String sellerAddress;
    private String sellerNip;

    private String customerName;
    private String customerAddress;
    private String customerNip;

    private String description;

    private BigDecimal netAmount;
    private BigDecimal vatRate;
    private BigDecimal vatAmount;
    private BigDecimal grossAmount;
    private String currency;

    private InvoiceStatus status;
    private AccountingExportStatus accountingStatus;

}
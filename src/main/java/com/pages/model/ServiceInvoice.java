package com.pages.model;

import com.pages.dto.ServiceInvoiceResponse;
import com.pages.enums.AccountingExportStatus;
import com.pages.enums.InvoiceStatus;
import com.pages.util.LogEntity;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(
        name = "service_invoices",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_service_invoice_charge",
                        columnNames = "service_charge_id"
                ),
                @UniqueConstraint(
                        name = "uk_service_invoice_number",
                        columnNames = "invoice_number"
                )
        }
)
public class ServiceInvoice extends LogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "service_charge_id", nullable = false)
    private ServiceCharge serviceCharge;

    @Column(nullable = false, length = 50)
    private String invoiceNumber;

    @Column(nullable = false)
    private LocalDate issueDate;

    @Column(nullable = false)
    private LocalDate serviceDate;

    // Seller snapshot

    @Column(nullable = false, length = 200)
    private String sellerName;

    @Column(nullable = false, length = 300)
    private String sellerAddress;

    @Column(nullable = false, length = 20)
    private String sellerNip;

    // Buyer snapshot

    @Column(nullable = false, length = 200)
    private String customerName;

    @Column(length = 300)
    private String customerAddress;

    @Column(length = 20)
    private String customerNip;

    // Invoice line

    @Column(nullable = false, length = 500)
    private String description;
    @Column(nullable = false)
    private String orderNumber;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal netAmount;

    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal vatRate;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal vatAmount;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal grossAmount;

    @Column(nullable = false, length = 3)
    @Builder.Default
    private String currency = "PLN";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    @Builder.Default
    private InvoiceStatus status = InvoiceStatus.ISSUED;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    @Builder.Default
    private AccountingExportStatus accountingStatus =
            AccountingExportStatus.PENDING;


    public static ServiceInvoiceResponse toResponse(ServiceInvoice invoice) {

        return ServiceInvoiceResponse.builder()
                .id(invoice.getId())
                .invoiceNumber(invoice.getInvoiceNumber())
                .issueDate(invoice.getIssueDate())
                .serviceDate(invoice.getServiceDate())

                .sellerName(invoice.getSellerName())
                .sellerAddress(invoice.getSellerAddress())
                .sellerNip(invoice.getSellerNip())

                .orderNumber(invoice.orderNumber)
                .customerName(invoice.getCustomerName())
                .customerAddress(invoice.getCustomerAddress())
                .customerNip(invoice.getCustomerNip())

                .description(invoice.getDescription())

                .netAmount(invoice.getNetAmount())
                .vatRate(invoice.getVatRate())
                .vatAmount(invoice.getVatAmount())
                .grossAmount(invoice.getGrossAmount())
                .currency(invoice.getCurrency())

                .status(invoice.getStatus())
                .accountingStatus(invoice.getAccountingStatus())
                .build();
    }

}
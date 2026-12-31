
package com.pages.service;

import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.pages.model.ServiceInvoice;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class InvoicePdfService {

    private final InvoiceService invoiceService;
    private final MessageSource messageSource;

    @Transactional(readOnly = true)
    public byte[] generatePdf(Long invoiceId) {

        ServiceInvoice invoice = invoiceService.getInvoice(invoiceId);

        Locale locale = LocaleContextHolder.getLocale();

        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {

            Document document = new Document(
                    PageSize.A4,
                    40,
                    40,
                    40,
                    40
            );

            PdfWriter.getInstance(document, output);

            document.open();

            Font titleFont = new Font(
                    Font.HELVETICA,
                    22,
                    Font.BOLD
            );

            Font headingFont = new Font(
                    Font.HELVETICA,
                    11,
                    Font.BOLD
            );

            Font normalFont = new Font(
                    Font.HELVETICA,
                    10
            );

            DateTimeFormatter dateFormatter =
                    DateTimeFormatter
                            .ofLocalizedDate(FormatStyle.MEDIUM)
                            .withLocale(locale);

            // =====================================================
            // INVOICE TITLE
            // =====================================================

            document.add(new Paragraph(
                    translate("invoice.title", locale),
                    titleFont
            ));

            document.add(new Paragraph(" "));

            document.add(new Paragraph(
                    invoice.getInvoiceNumber(),
                    headingFont
            ));

            document.add(new Paragraph(
                    translate("invoice.issueDate", locale) + ": " +
                            formatDate(invoice.getIssueDate(), dateFormatter),
                    normalFont
            ));

            document.add(new Paragraph(
                    translate("invoice.serviceDate", locale) + ": " +
                            formatDate(invoice.getServiceDate(), dateFormatter),
                    normalFont
            ));

            document.add(new Paragraph(" "));

            // =====================================================
            // SELLER
            // =====================================================

            document.add(new Paragraph(
                    translate("invoice.seller", locale),
                    headingFont
            ));

            document.add(new Paragraph(
                    invoice.getSellerName(),
                    normalFont
            ));

            document.add(new Paragraph(
                    invoice.getSellerAddress(),
                    normalFont
            ));

            document.add(new Paragraph(
                    translate("invoice.taxId", locale) + ": " +
                            invoice.getSellerNip(),
                    normalFont
            ));

            document.add(new Paragraph(" "));

            // =====================================================
            // CUSTOMER
            // =====================================================

            document.add(new Paragraph(
                    translate("invoice.buyer", locale),
                    headingFont
            ));

            document.add(new Paragraph(
                    invoice.getCustomerName(),
                    normalFont
            ));

            if (invoice.getCustomerAddress() != null
                    && !invoice.getCustomerAddress().isBlank()) {

                document.add(new Paragraph(
                        invoice.getCustomerAddress(),
                        normalFont
                ));
            }

            if (invoice.getCustomerNip() != null
                    && !invoice.getCustomerNip().isBlank()) {

                document.add(new Paragraph(
                        translate("invoice.taxId", locale) + ": " +
                                invoice.getCustomerNip(),
                        normalFont
                ));
            }

            document.add(new Paragraph(" "));

            // =====================================================
            // INVOICE ITEMS
            // =====================================================

            PdfPTable table = new PdfPTable(5);

            table.setWidthPercentage(100);

            table.setWidths(new float[]{
                    4,
                    1.5f,
                    1.5f,
                    1.5f,
                    1.5f
            });

            addCell(
                    table,
                    translate("invoice.serviceName", locale),
                    headingFont
            );

            addCell(
                    table,
                    translate("invoice.net", locale),
                    headingFont
            );

            addCell(
                    table,
                    translate("invoice.vatRate", locale),
                    headingFont
            );

            addCell(
                    table,
                    translate("invoice.vatAmount", locale),
                    headingFont
            );

            addCell(
                    table,
                    translate("invoice.gross", locale),
                    headingFont
            );

            // Resolve application-generated description in the
            // locale of the current invoice PDF request.
            String description =
                    invoiceService.getLocalizedDescription(invoice);

            addCell(table, description, normalFont);

            addCell(
                    table,
                    money(invoice.getNetAmount(), locale),
                    normalFont
            );

            addCell(
                    table,
                    percentage(invoice.getVatRate(), locale),
                    normalFont
            );

            addCell(
                    table,
                    money(invoice.getVatAmount(), locale),
                    normalFont
            );

            addCell(
                    table,
                    money(invoice.getGrossAmount(), locale),
                    normalFont
            );

            document.add(table);

            document.add(new Paragraph(" "));

            // =====================================================
            // TOTAL
            // =====================================================

            document.add(new Paragraph(
                    translate("invoice.totalDue", locale) + ": " +
                            money(invoice.getGrossAmount(), locale) +
                            " " + invoice.getCurrency(),
                    headingFont
            ));

            document.add(new Paragraph(" "));

            // =====================================================
            // FOOTER
            // =====================================================

            document.add(new Paragraph(
                    translate("invoice.issuedBy", locale) + " " +
                            invoice.getSellerName(),
                    normalFont
            ));

            document.close();

            return output.toByteArray();

        } catch (Exception e) {

            throw new IllegalStateException(
                    "Could not generate invoice PDF",
                    e
            );
        }
    }

    // =========================================================
    // TRANSLATION
    // =========================================================

    private String translate(String key, Locale locale) {

        return messageSource.getMessage(
                key,
                null,
                key,
                locale
        );
    }

    // =========================================================
    // DATE FORMATTING
    // =========================================================

    private String formatDate(
            java.time.LocalDate date,
            DateTimeFormatter formatter
    ) {

        return date == null ? "" : date.format(formatter);
    }

    // =========================================================
    // MONEY FORMATTING
    // =========================================================

    private String money(
            BigDecimal amount,
            Locale locale
    ) {

        if (amount == null) {
            return "0.00";
        }

        NumberFormat formatter =
                NumberFormat.getNumberInstance(locale);

        formatter.setMinimumFractionDigits(2);
        formatter.setMaximumFractionDigits(2);
        formatter.setRoundingMode(RoundingMode.HALF_UP);

        return formatter.format(amount);
    }

    // =========================================================
    // PERCENTAGE FORMATTING
    // =========================================================

    private String percentage(
            BigDecimal rate,
            Locale locale
    ) {

        if (rate == null) {
            return "0%";
        }

        NumberFormat formatter =
                NumberFormat.getNumberInstance(locale);

        formatter.setMinimumFractionDigits(0);
        formatter.setMaximumFractionDigits(2);
        formatter.setRoundingMode(RoundingMode.HALF_UP);

        return formatter.format(rate) + "%";
    }

    // =========================================================
    // PDF TABLE CELL
    // =========================================================

    private void addCell(
            PdfPTable table,
            String value,
            Font font
    ) {

        table.addCell(new Phrase(
                value == null ? "" : value,
                font
        ));
    }
}

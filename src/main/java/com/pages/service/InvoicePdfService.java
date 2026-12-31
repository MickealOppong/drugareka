
package com.pages.service;

import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.pages.model.ServiceInvoice;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;

@Slf4j
@Service
@RequiredArgsConstructor
public class InvoicePdfService {

    private final InvoiceService invoiceService;
    private final MessageSource messageSource;

    private static final String SELLER_EMAIL = "kontakt@kasoa.pl";
    private static final String MARKETPLACE = "www.kasoa.pl";

    private static final Color NAVY = new Color(89, 100, 71);
    private static final Color BLUE = new Color(133, 143, 112);
    private static final Color LIGHT_BLUE = new Color(233, 237, 223);
    private static final Color LIGHT_GREY = new Color(245, 246, 240);
    private static final Color BORDER = new Color(216, 221, 205);
    private static final Color DARK_GREY = new Color(91, 96, 80);
    private static final Color WHITE = Color.WHITE;

    @Transactional(readOnly = true)
    public byte[] generatePdf(Long invoiceId) {

        try {
            ServiceInvoice invoice = invoiceService.getInvoice(invoiceId);
            Locale locale = LocaleContextHolder.getLocale();

            try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {

                Document document = new Document(
                        PageSize.A4,
                        42,
                        42,
                        42,
                        42
                );

                try {
                    PdfWriter.getInstance(document, output);
                    document.open();

                    Font titleFont = new Font(
                            Font.HELVETICA, 25, Font.BOLD, NAVY
                    );

                    Font brandFont = new Font(
                            Font.HELVETICA, 16, Font.BOLD, BLUE
                    );

                    Font sectionFont = new Font(
                            Font.HELVETICA, 10, Font.BOLD, NAVY
                    );

                    Font labelFont = new Font(
                            Font.HELVETICA, 8, Font.BOLD, DARK_GREY
                    );

                    Font normalFont = new Font(
                            Font.HELVETICA, 9, Font.NORMAL, NAVY
                    );

                    Font smallFont = new Font(
                            Font.HELVETICA, 8, Font.NORMAL, DARK_GREY
                    );

                    Font tableHeaderFont = new Font(
                            Font.HELVETICA, 8, Font.BOLD, WHITE
                    );

                    Font totalFont = new Font(
                            Font.HELVETICA, 11, Font.BOLD, WHITE
                    );

                    DateTimeFormatter dateFormatter =
                            DateTimeFormatter
                                    .ofLocalizedDate(FormatStyle.MEDIUM)
                                    .withLocale(locale);

                    // HEADER

                    PdfPTable header = new PdfPTable(2);
                    header.setWidthPercentage(100);
                    header.setWidths(new float[]{65, 35});
                    header.setSpacingAfter(22);

                    PdfPCell titleCell = new PdfPCell();
                    titleCell.setBorder(Rectangle.NO_BORDER);
                    titleCell.setPadding(0);

                    Paragraph title = new Paragraph(
                            translate("invoice.title", locale),
                            titleFont
                    );
                    title.setSpacingAfter(5);

                    titleCell.addElement(title);
                    titleCell.addElement(new Paragraph(
                            safe(invoice.getSellerName()),
                            smallFont
                    ));

                    header.addCell(titleCell);

                    PdfPCell brandCell = new PdfPCell();
                    brandCell.setBorder(Rectangle.NO_BORDER);
                    brandCell.setHorizontalAlignment(Element.ALIGN_RIGHT);
                    brandCell.setVerticalAlignment(Element.ALIGN_MIDDLE);
                    brandCell.setPadding(0);

                    Paragraph brand = new Paragraph("kasoa.pl", brandFont);
                    brand.setAlignment(Element.ALIGN_RIGHT);
                    brandCell.addElement(brand);

                    Paragraph brandDescription = new Paragraph(
                            MARKETPLACE,
                            smallFont
                    );
                    brandDescription.setAlignment(Element.ALIGN_RIGHT);
                    brandCell.addElement(brandDescription);

                    header.addCell(brandCell);
                    document.add(header);

                    // INVOICE INFORMATION

                    PdfPTable invoiceInfo = new PdfPTable(2);
                    invoiceInfo.setWidthPercentage(100);
                    invoiceInfo.setWidths(new float[]{55, 45});
                    invoiceInfo.setSpacingAfter(22);

                    PdfPCell invoiceNumberCell =
                            createPanelCell(LIGHT_BLUE, 12);

                    invoiceNumberCell.addElement(new Paragraph(
                            translate("invoice.number", locale).toUpperCase(locale),
                            labelFont
                    ));

                    Paragraph invoiceNumber = new Paragraph(
                            safe(invoice.getInvoiceNumber()),
                            new Font(Font.HELVETICA, 13, Font.BOLD, NAVY)
                    );
                    invoiceNumber.setSpacingBefore(4);
                    invoiceNumberCell.addElement(invoiceNumber);

                    String orderNumber =
                            invoice.getServiceCharge() != null
                                    ? invoice.getServiceCharge().getOrderNumber()
                                    : null;

                    if (orderNumber != null && !orderNumber.isBlank()) {
                        Paragraph order = new Paragraph(
                                translate("invoice.orderNumber", locale)
                                        + ": " + orderNumber,
                                smallFont
                        );
                        order.setSpacingBefore(5);
                        invoiceNumberCell.addElement(order);
                    }

                    invoiceInfo.addCell(invoiceNumberCell);

                    PdfPCell datesCell = createPanelCell(LIGHT_GREY, 12);

                    addLabelValue(
                            datesCell,
                            translate("invoice.issueDate", locale),
                            formatDate(invoice.getIssueDate(), dateFormatter),
                            labelFont,
                            normalFont
                    );

                    addLabelValue(
                            datesCell,
                            translate("invoice.serviceDate", locale),
                            formatDate(invoice.getServiceDate(), dateFormatter),
                            labelFont,
                            normalFont
                    );

                    invoiceInfo.addCell(datesCell);
                    document.add(invoiceInfo);

                    // SELLER AND BUYER

                    PdfPTable parties = new PdfPTable(2);
                    parties.setWidthPercentage(100);
                    parties.setWidths(new float[]{50, 50});
                    parties.setSpacingAfter(22);

                    PdfPCell sellerCell = createPanelCell(LIGHT_GREY, 12);

                    sellerCell.addElement(new Paragraph(
                            translate("invoice.seller", locale).toUpperCase(locale),
                            sectionFont
                    ));

                    addText(sellerCell, invoice.getSellerName(), normalFont);
                    addText(sellerCell, invoice.getSellerAddress(), normalFont);

                    addText(
                            sellerCell,
                            translate("invoice.taxId", locale) + ": "
                                    + safe(invoice.getSellerNip()),
                            normalFont
                    );

                    addText(
                            sellerCell,
                            translate("invoice.email", locale) + ": "
                                    + SELLER_EMAIL,
                            normalFont
                    );

                    addText(
                            sellerCell,
                            translate("invoice.website", locale) + ": "
                                    + MARKETPLACE,
                            normalFont
                    );

                    parties.addCell(sellerCell);

                    PdfPCell buyerCell = createPanelCell(LIGHT_GREY, 12);

                    buyerCell.addElement(new Paragraph(
                            translate("invoice.buyer", locale).toUpperCase(locale),
                            sectionFont
                    ));

                    addText(buyerCell, invoice.getCustomerName(), normalFont);

                    addText(
                            buyerCell,
                            invoice.getCustomerAddress(),
                            normalFont
                    );

                    if (invoice.getCustomerNip() != null
                            && !invoice.getCustomerNip().isBlank()) {

                        addText(
                                buyerCell,
                                translate("invoice.taxId", locale) + ": "
                                        + invoice.getCustomerNip(),
                                normalFont
                        );
                    }

                    parties.addCell(buyerCell);
                    document.add(parties);

                    // SERVICE TABLE

                    PdfPTable table = new PdfPTable(5);
                    table.setWidthPercentage(100);
                    table.setWidths(new float[]{
                            4.2f, 1.4f, 1.3f, 1.5f, 1.5f
                    });
                    table.setSpacingAfter(18);

                    addHeaderCell(
                            table,
                            translate("invoice.serviceName", locale),
                            tableHeaderFont
                    );

                    addHeaderCell(
                            table,
                            translate("invoice.net", locale),
                            tableHeaderFont
                    );

                    addHeaderCell(
                            table,
                            translate("invoice.vatRate", locale),
                            tableHeaderFont
                    );

                    addHeaderCell(
                            table,
                            translate("invoice.vatAmount", locale),
                            tableHeaderFont
                    );

                    addHeaderCell(
                            table,
                            translate("invoice.gross", locale),
                            tableHeaderFont
                    );

                    String description =
                            invoiceService.getLocalizedDescription(invoice);

                    addBodyCell(
                            table,
                            description,
                            normalFont,
                            Element.ALIGN_LEFT
                    );

                    addBodyCell(
                            table,
                            money(invoice.getNetAmount(), locale),
                            normalFont,
                            Element.ALIGN_RIGHT
                    );

                    addBodyCell(
                            table,
                            percentage(invoice.getVatRate(), locale),
                            normalFont,
                            Element.ALIGN_RIGHT
                    );

                    addBodyCell(
                            table,
                            money(invoice.getVatAmount(), locale),
                            normalFont,
                            Element.ALIGN_RIGHT
                    );

                    addBodyCell(
                            table,
                            money(invoice.getGrossAmount(), locale),
                            normalFont,
                            Element.ALIGN_RIGHT
                    );

                    document.add(table);

                    // TOTAL

                    PdfPTable totalTable = new PdfPTable(2);
                    totalTable.setWidthPercentage(100);
                    totalTable.setWidths(new float[]{55, 45});
                    totalTable.setSpacingAfter(28);

                    PdfPCell emptyCell = new PdfPCell();
                    emptyCell.setBorder(Rectangle.NO_BORDER);
                    totalTable.addCell(emptyCell);

                    PdfPCell totalCell = new PdfPCell();
                    totalCell.setBackgroundColor(NAVY);
                    totalCell.setBorder(Rectangle.NO_BORDER);
                    totalCell.setPadding(13);

                    totalCell.addElement(new Paragraph(
                            translate("invoice.totalDue", locale)
                                    .toUpperCase(locale),
                            new Font(Font.HELVETICA, 8, Font.BOLD, WHITE)
                    ));

                    Paragraph totalAmount = new Paragraph(
                            money(invoice.getGrossAmount(), locale)
                                    + " " + safe(invoice.getCurrency()),
                            totalFont
                    );

                    totalAmount.setSpacingBefore(5);
                    totalCell.addElement(totalAmount);
                    totalTable.addCell(totalCell);

                    document.add(totalTable);

                    // FOOTER

                    PdfPTable footer = new PdfPTable(1);
                    footer.setWidthPercentage(100);

                    PdfPCell footerCell = new PdfPCell();
                    footerCell.setBorder(Rectangle.TOP);
                    footerCell.setBorderColor(BORDER);
                    footerCell.setPaddingTop(10);
                    footerCell.setHorizontalAlignment(Element.ALIGN_CENTER);

                    Paragraph footerText = new Paragraph(
                            translate("invoice.issuedBy", locale)
                                    + " " + safe(invoice.getSellerName()),
                            smallFont
                    );

                    footerText.setAlignment(Element.ALIGN_CENTER);
                    footerCell.addElement(footerText);

                    Paragraph contact = new Paragraph(
                            SELLER_EMAIL + "  |  " + MARKETPLACE,
                            smallFont
                    );

                    contact.setAlignment(Element.ALIGN_CENTER);
                    contact.setSpacingBefore(3);
                    footerCell.addElement(contact);

                    footer.addCell(footerCell);
                    document.add(footer);

                } finally {
                    if (document.isOpen()) {
                        document.close();
                    }
                }

                return output.toByteArray();
            }

        } catch (Exception e) {

            log.error(
                    "Invoice PDF generation failed. Invoice ID: {}",
                    invoiceId,
                    e
            );

            throw new IllegalStateException(
                    "Could not generate invoice PDF for invoice ID: "
                            + invoiceId,
                    e
            );
        }
    }

    private PdfPCell createPanelCell(Color background, float padding) {

        PdfPCell cell = new PdfPCell();
        cell.setBackgroundColor(background);
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setPadding(padding);
        cell.setVerticalAlignment(Element.ALIGN_TOP);

        return cell;
    }

    private void addLabelValue(
            PdfPCell cell,
            String label,
            String value,
            Font labelFont,
            Font valueFont
    ) {

        Paragraph paragraph = new Paragraph();
        paragraph.add(new Chunk(label + ": ", labelFont));
        paragraph.add(new Chunk(value, valueFont));
        paragraph.setSpacingAfter(8);

        cell.addElement(paragraph);
    }

    private void addText(PdfPCell cell, String value, Font font) {

        if (value == null || value.isBlank()) {
            return;
        }

        Paragraph paragraph = new Paragraph(value, font);
        paragraph.setSpacingBefore(4);

        cell.addElement(paragraph);
    }

    private void addHeaderCell(
            PdfPTable table,
            String value,
            Font font
    ) {

        PdfPCell cell = new PdfPCell(new Phrase(value, font));

        cell.setBackgroundColor(NAVY);
        cell.setBorderColor(NAVY);
        cell.setPadding(9);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);

        table.addCell(cell);
    }

    private void addBodyCell(
            PdfPTable table,
            String value,
            Font font,
            int alignment
    ) {

        PdfPCell cell = new PdfPCell(
                new Phrase(safe(value), font)
        );

        cell.setBackgroundColor(WHITE);
        cell.setBorderColor(BORDER);
        cell.setPadding(9);
        cell.setHorizontalAlignment(alignment);
        cell.setVerticalAlignment(Element.ALIGN_MIDDLE);

        table.addCell(cell);
    }

    private String translate(String key, Locale locale) {

        return messageSource.getMessage(
                key,
                null,
                key,
                locale
        );
    }

    private String formatDate(
            LocalDate date,
            DateTimeFormatter formatter
    ) {

        return date == null ? "" : date.format(formatter);
    }

    private String money(BigDecimal amount, Locale locale) {

        if (amount == null) {
            amount = BigDecimal.ZERO;
        }

        NumberFormat formatter =
                NumberFormat.getNumberInstance(locale);

        formatter.setMinimumFractionDigits(2);
        formatter.setMaximumFractionDigits(2);
        formatter.setRoundingMode(RoundingMode.HALF_UP);

        return formatter.format(amount);
    }

    private String percentage(BigDecimal rate, Locale locale) {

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

    private String safe(String value) {
        return value == null ? "" : value;
    }
}

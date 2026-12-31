
package com.pages.service;

import com.pages.model.ServiceInvoice;
import com.pages.repository.ServiceInvoiceRepo;

import lombok.RequiredArgsConstructor;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.util.CellRangeAddress;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class InvoiceExportService {

    private final ServiceInvoiceRepo invoiceRepository;

    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private static final String[] HEADERS = {
            "Invoice number",
            "Issue date",
            "Service date",
            "Seller name",
            "Seller address",
            "Seller NIP",
            "Customer name",
            "Customer address",
            "Customer NIP",
            "Description",
            "Net amount",
            "VAT rate",
            "VAT amount",
            "Gross amount",
            "Currency"
    };

    /**
     * Export selected invoices as CSV.
     * UTF-8 BOM is included for Microsoft Excel compatibility.
     */
    @Transactional(readOnly = true)
    public byte[] exportCsv(List<Long> invoiceIds) {

        List<ServiceInvoice> invoices = getSelectedInvoices(invoiceIds);

        StringBuilder csv = new StringBuilder();

        // UTF-8 BOM helps Excel recognise Polish characters.
        csv.append('\uFEFF');

        csv.append(String.join(";", HEADERS)).append("\r\n");

        for (ServiceInvoice invoice : invoices) {

            String[] values = {
                    invoice.getInvoiceNumber(),
                    formatDate(invoice.getIssueDate()),
                    formatDate(invoice.getServiceDate()),
                    invoice.getSellerName(),
                    invoice.getSellerAddress(),
                    invoice.getSellerNip(),
                    invoice.getCustomerName(),
                    invoice.getCustomerAddress(),
                    invoice.getCustomerNip(),
                    invoice.getDescription(),
                    decimal(invoice.getNetAmount()),
                    decimal(invoice.getVatRate()),
                    decimal(invoice.getVatAmount()),
                    decimal(invoice.getGrossAmount()),
                    invoice.getCurrency()
            };

            for (int i = 0; i < values.length; i++) {

                if (i > 0) {
                    csv.append(';');
                }

                csv.append(escapeCsv(values[i]));
            }

            csv.append("\r\n");
        }

        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Export selected invoices as an Excel XLSX workbook.
     */
    @Transactional(readOnly = true)
    public byte[] exportExcel(List<Long> invoiceIds) {

        List<ServiceInvoice> invoices = getSelectedInvoices(invoiceIds);

        try (
                Workbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream outputStream =
                        new ByteArrayOutputStream()
        ) {

            Sheet sheet = workbook.createSheet("Invoices");

            // Header style
            Font headerFont = workbook.createFont();
            headerFont.setBold(true);

            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFont(headerFont);
            headerStyle.setFillForegroundColor(
                    IndexedColors.GREY_25_PERCENT.getIndex()
            );
            headerStyle.setFillPattern(
                    FillPatternType.SOLID_FOREGROUND
            );
            headerStyle.setBorderBottom(BorderStyle.THIN);

            // Date style
            CellStyle dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(
                    workbook.createDataFormat().getFormat("yyyy-mm-dd")
            );

            // Monetary style
            CellStyle amountStyle = workbook.createCellStyle();
            amountStyle.setDataFormat(
                    workbook.createDataFormat().getFormat("#,##0.00")
            );

            // VAT rate style
            CellStyle rateStyle = workbook.createCellStyle();
            rateStyle.setDataFormat(
                    workbook.createDataFormat().getFormat("0.00")
            );

            // Header row
            Row headerRow = sheet.createRow(0);

            for (int i = 0; i < HEADERS.length; i++) {

                Cell cell = headerRow.createCell(i);
                cell.setCellValue(HEADERS[i]);
                cell.setCellStyle(headerStyle);
            }

            int rowIndex = 1;

            for (ServiceInvoice invoice : invoices) {

                Row row = sheet.createRow(rowIndex++);

                int col = 0;

                setText(row, col++, invoice.getInvoiceNumber());

                setDate(row, col++, invoice.getIssueDate(), dateStyle);
                setDate(row, col++, invoice.getServiceDate(), dateStyle);

                setText(row, col++, invoice.getSellerName());
                setText(row, col++, invoice.getSellerAddress());
                setText(row, col++, invoice.getSellerNip());

                setText(row, col++, invoice.getCustomerName());
                setText(row, col++, invoice.getCustomerAddress());
                setText(row, col++, invoice.getCustomerNip());

                setText(row, col++, invoice.getDescription());

                setNumber(row, col++, invoice.getNetAmount(), amountStyle);
                setNumber(row, col++, invoice.getVatRate(), rateStyle);
                setNumber(row, col++, invoice.getVatAmount(), amountStyle);
                setNumber(row, col++, invoice.getGrossAmount(), amountStyle);

                setText(row, col, invoice.getCurrency());
            }

            // Make the spreadsheet easier to use.
            sheet.createFreezePane(0, 1);

            if (!invoices.isEmpty()) {
                sheet.setAutoFilter(
                        new CellRangeAddress(
                                0,
                                invoices.size(),
                                0,
                                HEADERS.length - 1
                        )
                );
            }

            for (int i = 0; i < HEADERS.length; i++) {
                sheet.autoSizeColumn(i);
            }

            workbook.write(outputStream);

            return outputStream.toByteArray();

        } catch (IOException exception) {

            throw new IllegalStateException(
                    "Failed to generate invoice Excel export.",
                    exception
            );
        }
    }

    /**
     * Retrieve exactly the selected invoices.
     *
     * Preserves the order supplied by the frontend and fails
     * if any requested invoice does not exist.
     */
    private List<ServiceInvoice> getSelectedInvoices(
            List<Long> invoiceIds
    ) {

        if (invoiceIds == null || invoiceIds.isEmpty()) {
            throw new IllegalArgumentException(
                    "Select at least one invoice to export."
            );
        }

        if (invoiceIds.stream().anyMatch(
                id -> id == null || id <= 0
        )) {
            throw new IllegalArgumentException(
                    "Invalid invoice ID."
            );
        }

        if (invoiceIds.stream().distinct().count() != invoiceIds.size()) {
            throw new IllegalArgumentException(
                    "Duplicate invoice IDs are not allowed."
            );
        }

        Map<Long, ServiceInvoice> invoicesById =
                new LinkedHashMap<>();

        invoiceRepository.findAllById(invoiceIds)
                .forEach(invoice ->
                        invoicesById.put(invoice.getId(), invoice)
                );

        if (invoicesById.size() != invoiceIds.size()) {

            List<Long> missingIds = invoiceIds.stream()
                    .filter(id -> !invoicesById.containsKey(id))
                    .toList();

            throw new IllegalArgumentException(
                    "Invoices not found: " + missingIds
            );
        }

        return invoiceIds.stream()
                .map(invoicesById::get)
                .toList();
    }

    private void setText(
            Row row,
            int column,
            String value
    ) {
        Cell cell = row.createCell(column);
        cell.setCellValue(value == null ? "" : value);
    }

    private void setDate(
            Row row,
            int column,
            java.time.LocalDate value,
            CellStyle style
    ) {
        Cell cell = row.createCell(column);

        if (value != null) {
            cell.setCellValue(
                    java.sql.Date.valueOf(value)
            );
            cell.setCellStyle(style);
        }
    }

    private void setNumber(
            Row row,
            int column,
            BigDecimal value,
            CellStyle style
    ) {
        Cell cell = row.createCell(column);

        if (value != null) {
            cell.setCellValue(value.doubleValue());
            cell.setCellStyle(style);
        }
    }

    private String formatDate(java.time.LocalDate date) {
        return date == null ? "" : date.format(DATE_FORMAT);
    }

    private String decimal(BigDecimal value) {
        return value == null ? "" : value.toPlainString();
    }

    /**
     * Escape CSV values and protect against spreadsheet formula injection.
     */
    private String escapeCsv(String value) {

        if (value == null) {
            return "";
        }

        String safeValue = value;
        String trimmed = safeValue.stripLeading();

        if (!trimmed.isEmpty()
                && "=+-@\t\r".indexOf(trimmed.charAt(0)) >= 0) {

            safeValue = "'" + safeValue;
        }

        return "\"" + safeValue.replace("\"", "\"\"") + "\"";
    }
}


package com.pages.service;

import com.pages.dto.AddressResponse;
import com.pages.dto.InvoicePageResponse;
import com.pages.dto.ServiceInvoiceResponse;
import com.pages.enums.AccountingExportStatus;
import com.pages.enums.InvoiceStatus;
import com.pages.model.AppUser;
import com.pages.model.ServiceCharge;
import com.pages.model.ServiceInvoice;
import com.pages.repository.ServiceChargeRepo;
import com.pages.repository.ServiceInvoiceRepo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class InvoiceService {

    private final ServiceInvoiceRepo invoiceRepository;
    private final ServiceChargeRepo serviceChargeRepository;
    private final InvoiceSequenceService sequenceService;
    private final GlobalAddressService globalAddressService;
    private final AppUserDetailsService appUserDetailsService;
    private final MessageSource messageSource;

    private static final String SELLER_NAME = "Kasawa sp. z o.o.";

    private static final String SELLER_ADDRESS =
            "ul. Kostromska nr 55 lok. 95, " +
                    "97-300 Piotrków Trybunalski, Polska";

    private static final String SELLER_NIP = "7712946929";

    private static final BigDecimal VAT_RATE =
            new BigDecimal("23.00");

    private static final String SERVICE_DESCRIPTION_KEY =
            "invoice.description.serviceCharge";

    private static final String SERVICE_DESCRIPTION_PREFIX =
            "SERVICE_CHARGE_ORDER:";

    // =========================================================
    // CREATE INVOICE
    // =========================================================

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ServiceInvoice createInvoice(Long serviceChargeId) {

        Optional<ServiceInvoice> existing =
                invoiceRepository.findByServiceChargeId(serviceChargeId);

        if (existing.isPresent()) {
            return existing.get();
        }

        ServiceCharge charge = serviceChargeRepository
                .findById(serviceChargeId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Service charge not found: " + serviceChargeId
                        )
                );

        AppUser buyer = charge.getBuyer();

        String customerName =
                buyer.getFirstName() + " " + buyer.getLastName();

        AddressResponse address =
                globalAddressService.getAddress(buyer);

        String customerAddress = address == null ? "" :
                Stream.of(
                                address.street(),
                                address.postalCode(),
                                address.city(),
                                address.country(),
                                address.contact()
                        )
                        .filter(Objects::nonNull)
                        .map(String::trim)
                        .filter(value -> !value.isEmpty())
                        .collect(Collectors.joining(", "));

        /*
         * Keep invoice descriptions language-independent.
         * The PDF generator translates application-generated
         * descriptions using the request locale.
         */
        String description = charge.getDescription() != null
                ? charge.getDescription()
                : SERVICE_DESCRIPTION_PREFIX + charge.getOrderNumber();

        String orderNumber = charge
                .getOrderNumber();

        ServiceInvoice invoice = ServiceInvoice.builder()
                .serviceCharge(charge)
                .invoiceNumber(sequenceService.nextInvoiceNumber())
                .issueDate(LocalDate.now())
                .serviceDate(LocalDate.now())

                .sellerName(SELLER_NAME)
                .sellerAddress(SELLER_ADDRESS)
                .sellerNip(SELLER_NIP)

                .orderNumber(orderNumber)
                .customerName(customerName.trim())
                .customerAddress(customerAddress)

                .description(description)

                .netAmount(charge.getNetAmount())
                .vatRate(VAT_RATE)
                .vatAmount(charge.getVatAmount())
                .grossAmount(charge.getGrossAmount())
                .currency(charge.getCurrency())

                .status(InvoiceStatus.ISSUED)
                .accountingStatus(AccountingExportStatus.PENDING)
                .build();

        return invoiceRepository.save(invoice);
    }

    // =========================================================
    // INTERNAL INVOICE LOOKUP
    // =========================================================

    @Transactional(readOnly = true)
    public ServiceInvoice getInvoice(Long invoiceId) {

        return invoiceRepository.findById(invoiceId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Invoice not found: " + invoiceId
                        )
                );
    }

    // =========================================================
    // CUSTOMER INVOICE LOOKUP
    // =========================================================

    @Transactional(readOnly = true)
    public ServiceInvoiceResponse getCustomerInvoice(
            Jwt jwt,
            Long invoiceId
    ) {

        if (jwt == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    translate("api.listing.auth.required",
                            "Authentication required.")
            );
        }

        AppUser user = appUserDetailsService
                .getAppUserByUsername(jwt.getSubject());

        ServiceInvoice invoice = invoiceRepository
                .findByIdAndServiceChargeBuyerId(
                        invoiceId,
                        user.getId()
                )
                .orElseThrow(() ->
                        new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                translate(
                                        "invoice.notFound",
                                        "Invoice not found."
                                )
                        )
                );

        return toLocalizedResponse(invoice);
    }

    // =========================================================
    // ADMIN INVOICE LIST
    // =========================================================

    @Transactional(readOnly = true)
    public InvoicePageResponse getInvoices(
            LocalDate startDate,
            LocalDate endDate,
            int page,
            int size
    ) {

        validateDateRange(startDate, endDate);
        validatePagination(page, size);

        int pageIndex = page == 0 ? 0 : page - 1;

        Pageable pageable = PageRequest.of(
                pageIndex,
                size,
                Sort.by(
                        Sort.Order.desc("issueDate"),
                        Sort.Order.desc("id")
                )
        );

        Page<ServiceInvoiceResponse> invoices =
                invoiceRepository.findAllByIssueDateBetween(
                                startDate,
                                endDate,
                                pageable
                        )
                        .map(inv->{
                            return toLocalizedResponse(inv);
                        });

        log.info(
                "Retrieved {} admin invoices from page {}",
                invoices.getNumberOfElements(),
                invoices.getNumber()
        );

        return InvoicePageResponse.builder()
                .invoiceList(invoices.getContent())
                .page(invoices.getNumber())
                .pageSize(invoices.getSize())
                .totalPages(invoices.getTotalPages())
                .totalElements(invoices.getTotalElements())
                .accumulatedItems(
                        getAccumulatedItemsFromPage(
                                invoices.getNumber(),
                                invoices.getSize(),
                                invoices.getTotalElements()
                        )
                )
                .build();
    }

    // =========================================================
    // CUSTOMER INVOICE LIST
    // =========================================================

    @Transactional(readOnly = true)
    public InvoicePageResponse getCustomerInvoices(
            Jwt jwt,
            LocalDate startDate,
            LocalDate endDate,
            int page,
            int size
    ) {

        if (jwt == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    translate(
                            "api.listing.auth.required",
                            "Authentication required."
                    )
            );
        }

        validateDateRange(startDate, endDate);
        validatePagination(page, size);

        AppUser customer = appUserDetailsService
                .getAppUserByUsername(jwt.getSubject());

        Pageable pageable = PageRequest.of(
                page,
                size,
                Sort.by(
                        Sort.Order.desc("issueDate"),
                        Sort.Order.desc("id")
                )
        );

        Page<ServiceInvoice> invoices =
                invoiceRepository
                        .findAllByServiceChargeBuyerIdAndIssueDateBetween(
                                customer.getId(),
                                startDate,
                                endDate,
                                pageable
                        );

        List<ServiceInvoiceResponse> invoiceList =
                invoices.getContent()
                        .stream()
                        .map(invoice->{
                            return toLocalizedResponse(invoice);
                        })
                        .toList();

        return InvoicePageResponse.builder()
                .invoiceList(invoiceList)
                .page(invoices.getNumber())
                .totalPages(invoices.getTotalPages())
                .totalElements(invoices.getTotalElements())
                .pageSize(invoices.getSize())
                .accumulatedItems(
                        getAccumulatedItemsFromPage(
                                invoices.getNumber(),
                                invoices.getSize(),
                                invoices.getTotalElements()
                        )
                )
                .build();
    }

    // =========================================================
    // LOCALIZED SERVICE DESCRIPTION
    // =========================================================

    /**
     * Resolves application-generated invoice descriptions
     * using the locale of the current PDF request.
     *
     * Call this from InvoicePdfService when rendering the
     * invoice description.
     */
    public String getLocalizedDescription(ServiceInvoice invoice) {
        if (invoice == null || invoice.getDescription() == null) {
            return "";
        }

        String description = invoice.getDescription().trim();

        Locale locale = LocaleContextHolder.getLocale();

        if ("Service charge earned".equalsIgnoreCase(description)) {
            return messageSource.getMessage(
                    "invoice.description.serviceChargeEarned",
                    null,
                    description,
                    locale
            );
        }

        if ("Service charge reversal for unfulfilled order".equalsIgnoreCase(description)) {
            return messageSource.getMessage(
                    "serviceCharge.reversal.unfulfilledOrder",
                    null,
                    description,
                    locale
            );
        }

        if (description.startsWith(SERVICE_DESCRIPTION_PREFIX)) {
            String orderNumber = description.substring(
                    SERVICE_DESCRIPTION_PREFIX.length()
            );

            return messageSource.getMessage(
                    SERVICE_DESCRIPTION_KEY,
                    new Object[]{orderNumber},
                    description,
                    locale
            );
        }

        return description;
    }

    // =========================================================
    // VALIDATION
    // =========================================================

    private void validateDateRange(
            LocalDate startDate,
            LocalDate endDate
    ) {

        if (startDate == null || endDate == null) {
            throw new IllegalArgumentException(
                    "Invoice start date and end date are required."
            );
        }

        if (startDate.isAfter(endDate)) {
            throw new IllegalArgumentException(
                    "Start date cannot be after end date."
            );
        }
    }

    private void validatePagination(int page, int size) {

        if (page < 0) {
            throw new IllegalArgumentException(
                    "Page number cannot be negative."
            );
        }

        if (size <= 0 || size > 100) {
            throw new IllegalArgumentException(
                    "Page size must be between 1 and 100."
            );
        }
    }

    // =========================================================
    // PAGINATION HELPER
    // =========================================================

    public int getAccumulatedItemsFromPage(
            int currentPage,
            int pageSize,
            long totalElements
    ) {

        return (int) Math.min(
                (long) (currentPage + 1) * pageSize,
                totalElements
        );
    }

    // =========================================================
    // MESSAGE TRANSLATION
    // =========================================================

    private String translate(String key, String fallback) {

        Locale locale = LocaleContextHolder.getLocale();

        return messageSource.getMessage(
                key,
                null,
                fallback,
                locale
        );
    }

    private ServiceInvoiceResponse toLocalizedResponse(ServiceInvoice invoice) {
        ServiceInvoiceResponse response = ServiceInvoice.toResponse(invoice);

        return ServiceInvoiceResponse.builder()
                .id(response.getId())
                .invoiceNumber(response.getInvoiceNumber())
                .issueDate(response.getIssueDate())
                .serviceDate(response.getServiceDate())
                .sellerName(response.getSellerName())
                .sellerAddress(response.getSellerAddress())
                .sellerNip(response.getSellerNip())
                .customerName(response.getCustomerName())
                .customerAddress(response.getCustomerAddress())
                .customerNip(response.getCustomerNip())
                .description(getLocalizedDescription(invoice))
                .netAmount(response.getNetAmount())
                .vatRate(response.getVatRate())
                .vatAmount(response.getVatAmount())
                .orderNumber(response.getOrderNumber())
                .grossAmount(response.getGrossAmount())
                .currency(response.getCurrency())
                .status(response.getStatus())
                .accountingStatus(response.getAccountingStatus())
                .build();
    }
}

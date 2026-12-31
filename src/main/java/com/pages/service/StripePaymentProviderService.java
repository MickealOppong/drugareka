package com.pages.service;

import com.pages.dto.AddressResponse;
import com.pages.model.*;
import com.pages.repository.AppUserRepo;
import com.stripe.StripeClient;
import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.StripeException;
import com.stripe.model.Customer;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.CustomerCreateParams;
import com.stripe.param.CustomerUpdateParams;
import com.stripe.param.checkout.SessionCreateParams;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class StripePaymentProviderService {

    @Value("${stripe.success-url}")
    private String successUrl;

    @Value("${stripe.api-key}")
    private String stripeSecretKey;

    @Value("${app.domain}")
    private String domain_url;



    private final GlobalAddressService addressService;
    private final AppUserRepo appUserRepo;
    private final MessageSource messageSource;


    @Transactional
    public String createStripeCustomerId(ListingOrder order) throws StripeException {

        Long userId = order.getBuyer().getId();

        // Lock buyer row to prevent concurrent customer creation or updates.
        AppUser appUser = appUserRepo.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        messageSource.getMessage(
                                "checkout.order.person.unathorized",
                                null,
                                LocaleContextHolder.getLocale()
                        )
                ));

        AddressResponse address = addressService.getAddress(appUser);

        if (address == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    messageSource.getMessage(
                            "checkout.address.required",
                            null,
                            "checkout.address.required",
                            LocaleContextHolder.getLocale()
                    )
            );
        }

        String country = "PL";

        String name = (
                appUser.getFirstName() + " " + appUser.getLastName()
        ).trim();

        CustomerCreateParams.Address createAddress =
                CustomerCreateParams.Address.builder()
                        .setLine1(address.street())
                        .setCity(address.city())
                        .setPostalCode(address.postalCode())
                        .setCountry(country)
                        .build();

        String stripeCustomerId = appUser.getStripeCustomerId();

        if (stripeCustomerId != null && !stripeCustomerId.isBlank()) {

            // Update existing Stripe Customer.
            CustomerUpdateParams.Address updateAddress =
                    CustomerUpdateParams.Address.builder()
                            .setLine1(address.street())
                            .setCity(address.city())
                            .setPostalCode(address.postalCode())
                            .setCountry(country)
                            .build();

            CustomerUpdateParams updateParams =
                    CustomerUpdateParams.builder()
                            .setEmail(appUser.getUsername())
                            .setName(name)
                            .setPhone(address.contact())
                            .setAddress(updateAddress)
                            .build();

            Customer customer = Customer.retrieve(stripeCustomerId);
            customer.update(updateParams);

            return customer.getId();
        }

        // Create new Stripe Customer.
        CustomerCreateParams createParams =
                CustomerCreateParams.builder()
                        .setEmail(appUser.getUsername())
                        .setName(name)
                        .setPhone(address.contact())
                        .setAddress(createAddress)
                        .putMetadata(
                                "kasoa_user_id",
                                String.valueOf(userId)
                        )
                        .build();

        RequestOptions requestOptions =
                RequestOptions.builder()
                        .setIdempotencyKey("kasoa-customer-" + userId)
                        .build();

        Customer customer = Customer.create(createParams, requestOptions);

        appUser.setStripeCustomerId(customer.getId());
        appUserRepo.save(appUser);

        return customer.getId();
    }


    private String normalizePhoneE164(String rawPhone, String countryCode) {
        if (rawPhone == null || rawPhone.isBlank()) {
            return null;
        }

        // Keep only digits and leading '+'
        String cleaned = rawPhone.trim().replaceAll("[^\\d+]", "");

        if (cleaned.startsWith("00")) {
            return "+" + cleaned.substring(2);
        }

        if (cleaned.startsWith("+")) {
            return cleaned;
        }

        // If user typed 48500123456 without '+'
        if ("PL".equalsIgnoreCase(countryCode) && cleaned.startsWith("48") && cleaned.length() == 11) {
            return "+" + cleaned;
        }

        // Default bare 9-digit Polish number
        if ("PL".equalsIgnoreCase(countryCode) && cleaned.length() == 9) {
            return "+48" + cleaned;
        }

        return cleaned; // Or map other country codes if needed
    }

    public Session createEmbeddedConnectCheckoutSession(
            ListingOrder order,
            String userLocale
            ) throws Exception {
        try {
            if (order == null
                    || order.getItems() == null
                    || order.getItems().isEmpty()) {
                throw new IllegalArgumentException(
                        "Cannot create checkout for an empty order."
                );
            }

            String locale = userLocale == null
                    ? "pl"
                    : userLocale.trim().toLowerCase(Locale.ROOT);

            SessionCreateParams.Locale stripeLocale =
                    switch (locale) {
                        case "pl" -> SessionCreateParams.Locale.PL;
                        case "en" -> SessionCreateParams.Locale.EN;
                        default -> SessionCreateParams.Locale.AUTO;
                    };

            if (successUrl == null || successUrl.isBlank()) {
                throw new IllegalStateException(
                        "Stripe Checkout return URL is not configured."
                );
            }

            URI returnUri = URI.create(successUrl.trim());

            if (!"https".equalsIgnoreCase(returnUri.getScheme())
                    || returnUri.getHost() == null
                    || returnUri.getUserInfo() != null) {
                throw new IllegalStateException(
                        "Stripe Checkout return URL must be a valid HTTPS URL."
                );
            }

            String submitMessage = "pl".equals(locale)
                    ? "Zapłać i zabezpiecz zamówienie"
                    : "Pay and secure your order";

            //receipt email
            String buyerEmail = order.getBuyer().getUsername();
            String name = order.getBuyer().getFirstName()+" "+order.getBuyer().getLastName();

            //stripe seller account for onBehalfOf field

            Set<Long> uniqueSellerIds = order.getItems().stream()
                    .map(ListingOrderItem::getSeller)
                    .map(SellerProfile::getId)
                    .collect(Collectors.toSet());


            //buyer address
            AddressResponse customerAddressBook =addressService.getAddress(order.getBuyer());
            String street = customerAddressBook.street();
            String city = customerAddressBook.city();
            String postCode = customerAddressBook.postalCode();
            String contact = customerAddressBook.contact();
            String formattedPhone = normalizePhoneE164(contact, "PL");
            //additional identification
            Map<String,String> metaMap = new HashMap<>();
            metaMap.put("payment_purpose","ORDER");
            metaMap.put("order_id",order.getId().toString());

            SessionCreateParams.CustomText customText =
                    SessionCreateParams.CustomText.builder()
                            .setSubmit(
                                    SessionCreateParams.CustomText.Submit
                                            .builder()
                                            .setMessage(submitMessage)
                                            .build()
                            )
                            .build();

            SessionCreateParams.Builder params =
                    SessionCreateParams.builder()
                            .setUiMode(
                                    SessionCreateParams.UiMode.HOSTED_PAGE
                            )
                            .setMode(
                                    SessionCreateParams.Mode.PAYMENT
                            )
                            // 2. Allow Checkout to sync any address/name edits back to the Customer
                            .setCustomerUpdate(
                                    SessionCreateParams.CustomerUpdate.builder()
                                            .setAddress(SessionCreateParams.CustomerUpdate.Address.AUTO)
                                            .setShipping(SessionCreateParams.CustomerUpdate.Shipping.AUTO)
                                            .setName(SessionCreateParams.CustomerUpdate.Name.AUTO)
                                            .build()
                            )
                            // 3. Prefills billing address from Customer.address without forcing re-entry
                            .setBillingAddressCollection(
                                    SessionCreateParams.BillingAddressCollection.AUTO
                            )
                            .setBillingAddressCollection(
                                    SessionCreateParams.BillingAddressCollection.AUTO
                            )
                            .setCustomer(createStripeCustomerId(order))
                            .setSuccessUrl(successUrl
                                    + "/success?session_id={CHECKOUT_SESSION_ID}")
                            .setCustomText(customText)
                            .setLocale(stripeLocale)
                            .setExpiresAt(
                                    Instant.now()
                                            .plus(30, ChronoUnit.MINUTES)
                                            .getEpochSecond()
                            )
                            .setPaymentIntentData(SessionCreateParams.PaymentIntentData.builder().setTransferGroup(order.getOrderNumber())
                                    .setReceiptEmail(buyerEmail)
                                    .setShipping(
                                            SessionCreateParams.PaymentIntentData.Shipping.builder()
                                                    .setName(name)
                                                    .setPhone(formattedPhone)
                                                    .setAddress(
                                                            SessionCreateParams.PaymentIntentData.Shipping.Address.builder()
                                                                    .setLine1(street)
                                                                    .setPostalCode(postCode)
                                                                    .setCity(city)
                                                                    .setCountry("PL")
                                                                    .build()
                                                    )
                                                    .build()
                                    )
                                    .putAllMetadata(metaMap)
                                    .build()

                            )

                            .setClientReferenceId(order.getOrderNumber())
                            .setIntegrationIdentifier("web_kasoa")
                            .putAllMetadata(metaMap);

            for (ListingOrderItem item : order.getItems()) {
                if (item == null) {
                    throw new IllegalArgumentException(
                            "Order contains a null item."
                    );
                }

                BigDecimal sellerPrice = item.getSellerPrice().add(item.getShippingCost()).add(item.getServiceCharge());

                if (sellerPrice.signum() <= 0) {
                    throw new IllegalArgumentException(
                            "A valid positive price is required for order item "
                                    + item.getId()
                    );
                }

                // PLN has two decimal places. Reject invalid precision instead
                // of silently truncating fractional grosze.
                long amountInGrosze = sellerPrice
                        .setScale(2, RoundingMode.UNNECESSARY)
                        .movePointRight(2)
                        .longValueExact();

                String productName = item.getProductNameSnapshot();

                SessionCreateParams.LineItem.PriceData.ProductData productData =
                        SessionCreateParams.LineItem.PriceData.ProductData
                                .builder()
                                .setName(productName)
                                .build();

                SessionCreateParams.LineItem.PriceData priceData =
                        SessionCreateParams.LineItem.PriceData.builder()
                                .setCurrency("pln")
                                .setUnitAmount(amountInGrosze)
                                .setProductData(productData)
                                .build();

                SessionCreateParams.LineItem lineItem =
                        SessionCreateParams.LineItem.builder()
                                .setPriceData(priceData)
                                .setQuantity(1L)
                                .build();

                params.addLineItem(lineItem);
            }
            // Use a stable key for retries of the same checkout operation.
            String idempotencyKey = "checkout-order-" + order.getId();

            RequestOptions requestOptions = RequestOptions.builder()
                    .setIdempotencyKey(idempotencyKey)
                    .build();

            return Session.create(params.build(), requestOptions);
        } catch (InvalidRequestException e) {
            log.error("Stripe API Invalid Request: Code={}, Param={}", e.getCode(), e.getParam(), e);

            // Bubble up Stripe's exact message (e.g., "You cannot create a charge...")
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, // Use 400 instead of 502 for client-side configuration bugs
                    e.getMessage(),
                    e
            );

        } catch (StripeException e) {
            log.error(
                    "Stripe Checkout session creation failed. Code: {}, Message: {}",
                    e.getCode(),
                    e.getMessage(),
                    e
            );

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Stripe Checkout session creation failed.",
                    e
            );

        } catch (IllegalArgumentException | IllegalStateException e) {
            log.warn("Invalid Checkout session configuration or order: {}",
                    e.getMessage());

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    e.getMessage(),
                    e
            );

        } catch (Exception e) {
            log.error("Unexpected Checkout session creation failure.", e);

            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Failed to create Checkout session.",
                    e
            );
        }
    }

    public Session createEmbeddedConnectCheckoutSessionShipmentCost(
           OrderDispute order,
            String userLocale
    ) throws Exception {
        try {
            if (order == null) {
                throw new IllegalArgumentException(
                        "Cannot create checkout for an empty order."
                );
            }

            String locale = userLocale == null
                    ? "pl"
                    : userLocale.trim().toLowerCase(Locale.ROOT);

            SessionCreateParams.Locale stripeLocale =
                    switch (locale) {
                        case "pl" -> SessionCreateParams.Locale.PL;
                        case "en" -> SessionCreateParams.Locale.EN;
                        default -> SessionCreateParams.Locale.AUTO;
                    };

            if (successUrl == null || successUrl.isBlank()) {
                throw new IllegalStateException(
                        "Stripe Checkout return URL is not configured."
                );
            }

            URI returnUri = URI.create(successUrl.trim());

            if (!"https".equalsIgnoreCase(returnUri.getScheme())
                    || returnUri.getHost() == null
                    || returnUri.getUserInfo() != null) {
                throw new IllegalStateException(
                        "Stripe Checkout return URL must be a valid HTTPS URL."
                );
            }


            //receipt email
            String sellerEmail = order.getListingOrderItem().getSeller().getUser().getUsername();

            //stripe seller account for onBehalfOf field
            Map<String,String> metaMap = new HashMap<>();
            metaMap.put("payment_purpose","RETURN_SHIPPING");
            metaMap.put("dispute_id",order.getId().toString());

            SessionCreateParams.Builder params =
                    SessionCreateParams.builder()
                            .setUiMode(
                                    SessionCreateParams.UiMode.HOSTED_PAGE
                            )
                            .setMode(
                                    SessionCreateParams.Mode.PAYMENT
                            )
                            .setSuccessUrl(successUrl
                                    + "/success?session_id={CHECKOUT_SESSION_ID}")
                            .setLocale(stripeLocale)
                            .setExpiresAt(
                                    Instant.now()
                                            .plus(30, ChronoUnit.MINUTES)
                                            .getEpochSecond()
                            )
                            .setPaymentIntentData(SessionCreateParams.PaymentIntentData.builder()
                                    .setTransferGroup(order.getOrderNumber()
                                    )
                                    .putAllMetadata(metaMap)
                                    .setReceiptEmail(sellerEmail)
                                    .build()

                            )
                            .setClientReferenceId(order.getOrderNumber())
                            .setIntegrationIdentifier("web_kasoa")
                            .putAllMetadata(metaMap);
            BigDecimal netShippingCost= order.getListingOrderItem().getShippingCost();
            BigDecimal serviceCharge= order.getListingOrderItem().getServiceCharge();
            BigDecimal netRecoverable = netShippingCost.add(serviceCharge);


            if (netRecoverable.signum() <= 0) {
                throw new IllegalArgumentException(
                        "A valid positive price is required for order item "
                                + order.getId()
                );
            }


            log.info("Marketplace Ledger Symmetries -> Net Shipping: {} zł | Gross Cost with Fees: {} zł",
                    netShippingCost, netRecoverable);



            // PLN has two decimal places. Reject invalid precision instead
            // of silently truncating fractional grosze.
            long amountInGrosze = netRecoverable
                    .setScale(2, RoundingMode.UNNECESSARY)
                    .movePointRight(2)
                    .longValueExact();

            String productName = "Return label cost + service charge";

            SessionCreateParams.LineItem.PriceData.ProductData productData =
                    SessionCreateParams.LineItem.PriceData.ProductData
                            .builder()
                            .setName(productName)
                            .build();

            SessionCreateParams.LineItem.PriceData priceData =
                    SessionCreateParams.LineItem.PriceData.builder()
                            .setCurrency("pln")
                            .setUnitAmount(amountInGrosze)
                            .setProductData(productData)
                            .build();

            SessionCreateParams.LineItem lineItem =
                    SessionCreateParams.LineItem.builder()
                            .setPriceData(priceData)
                            .setQuantity(1L)
                            .build();

            params.addLineItem(lineItem);

            // Use a stable key for retries of the same checkout operation.
            String idempotencyKey =
                    "return-shipping-" + order.getId() + "-" + UUID.randomUUID();

            RequestOptions requestOptions = RequestOptions.builder()
                    .setIdempotencyKey(idempotencyKey)
                    .build();

            return  Session.create(params.build(),requestOptions);
        } catch (InvalidRequestException e) {
            log.error("Stripe API Invalid Request: Code={}, Param={}", e.getCode(), e.getParam(), e);

            // Bubble up Stripe's exact message (e.g., "You cannot create a charge...")
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, // Use 400 instead of 502 for client-side configuration bugs
                    e.getMessage(),
                    e
            );

        } catch (StripeException e) {
            log.error(
                    "Stripe Checkout session creation failed. Code: {}, Message: {}",
                    e.getCode(),
                    e.getMessage(),
                    e
            );

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Stripe Checkout session creation failed.",
                    e
            );

        } catch (IllegalArgumentException | IllegalStateException e) {
            log.warn("Invalid Checkout session configuration or order: {}",
                    e.getMessage());

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    e.getMessage(),
                    e
            );

        } catch (Exception e) {
            log.error("Unexpected Checkout session creation failure.", e);

            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Failed to create Checkout session.",
                    e
            );
        }
    }




    public Map<String, String> getCheckoutSessionStatus(String sessionId) throws Exception {
        StripeClient client = new StripeClient(stripeSecretKey);

        // Retrieve the full session context state straight from the Stripe cloud server clusters
        com.stripe.model.checkout.Session session = client.v1().checkout().sessions().retrieve(sessionId);

        Map<String, String> resultMap = new HashMap<>();
        resultMap.put("status", session.getStatus()); // Returns "complete", "open", or "expired"
        resultMap.put("customerEmail", session.getCustomerDetails() != null ? session.getCustomerDetails().getEmail() : "anonymous");

        return resultMap;
    }



}

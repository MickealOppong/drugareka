package com.pages.service;

import com.pages.dto.TrackingRequest;
import com.pages.enums.TrackingEvent;
import com.pages.repository.TrackingStatisticRepo;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class TrackingService {

    private final TrackingStatisticRepo trackingStatisticRepository;

    private static final ZoneId ZONE_ID =
            ZoneId.of("Europe/Warsaw");

    private static final Pattern CAMPAIGN_PATTERN =
            Pattern.compile("[a-z0-9_-]{1,100}");

    private static final Set<String> ALLOWED_PATHS = Set.of(
            "/",
            "/shop",
            "/sell",
            "/register",
            "/login",
            "/cart",
            "/checkout",
            "/category",
            "/product",
            "/vip",
            "/other"
    );

    private static final Set<String> ALLOWED_SOURCES = Set.of(
            "direct",
            "google",
            "facebook",
            "instagram",
            "tiktok",
            "referral",
            "other"
    );

    private static final Set<TrackingEvent> CLIENT_EVENTS = Set.of(
            TrackingEvent.PAGE_VIEWED,
            TrackingEvent.CATEGORY_VIEWED,
            TrackingEvent.PRODUCT_VIEWED,
            TrackingEvent.PRODUCT_CLICKED,
            TrackingEvent.PRODUCT_SEARCHED,
            TrackingEvent.SEARCH_NO_RESULTS,
            TrackingEvent.SELL_CLICKED,
            TrackingEvent.REGISTRATION_STARTED,
            TrackingEvent.VIP_CLICKED,
            TrackingEvent.LISTING_STARTED,
            TrackingEvent.ADDED_TO_CART,
            TrackingEvent.CHECKOUT_STARTED
    );

    private static final Set<TrackingEvent> LISTING_EVENTS = Set.of(
            TrackingEvent.PRODUCT_VIEWED,
            TrackingEvent.PRODUCT_CLICKED,
            TrackingEvent.ADDED_TO_CART,
            TrackingEvent.CHECKOUT_STARTED
    );

    private static final Set<TrackingEvent> REQUIRED_LISTING_EVENTS = Set.of(
            TrackingEvent.PRODUCT_VIEWED,
            TrackingEvent.PRODUCT_CLICKED,
            TrackingEvent.ADDED_TO_CART
    );

    private static final Set<TrackingEvent> CATEGORY_EVENTS = Set.of(
            TrackingEvent.CATEGORY_VIEWED,
            TrackingEvent.PRODUCT_CLICKED,
            TrackingEvent.PRODUCT_VIEWED,
            TrackingEvent.ADDED_TO_CART,
            TrackingEvent.PRODUCT_SEARCHED,
            TrackingEvent.SEARCH_NO_RESULTS
    );

    // =========================================================
    // Client-side tracking
    // =========================================================

    @Transactional
    public void track(TrackingRequest request) {

        if (request == null || request.getEvent() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Tracking event is required."
            );
        }

        TrackingEvent event = request.getEvent();

        if (!CLIENT_EVENTS.contains(event)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported client tracking event."
            );
        }

        recordEvent(
                event,
                request.getPagePath(),
                request.getTrafficSource(),
                request.getCampaign(),
                request.getListingId(),
                request.getCategoryId(),
                request.getSearchTerm()
        );
    }

    // =========================================================
    // Central event recording
    // =========================================================

    private void recordEvent(
            TrackingEvent event,
            String pagePath,
            String trafficSource,
            String campaign,
            Long listingId,
            Long categoryId,
            String searchTerm
    ) {

        long normalizedListingId =
                LISTING_EVENTS.contains(event)
                        ? normalizeId(listingId)
                        : 0L;

        long normalizedCategoryId =
                CATEGORY_EVENTS.contains(event)
                        ? normalizeId(categoryId)
                        : 0L;

        if (REQUIRED_LISTING_EVENTS.contains(event)
                && normalizedListingId == 0L) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Listing ID is required."
            );
        }

        if (event == TrackingEvent.CATEGORY_VIEWED
                && normalizedCategoryId == 0L) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Category ID is required."
            );
        }

        trackingStatisticRepository.incrementEvent(
                LocalDate.now(ZONE_ID),
                event.name(),
                normalizePath(pagePath),
                normalizeSource(trafficSource),
                normalizeCampaign(campaign),
                normalizedListingId,
                normalizedCategoryId,
                normalizeSearchTerm(event, searchTerm)
        );
    }

    // =========================================================
    // ID normalization
    // =========================================================

    private String normalizeSearchTerm(TrackingEvent event, String value) {
        if (event != TrackingEvent.PRODUCT_SEARCHED && event != TrackingEvent.SEARCH_NO_RESULTS) return "";
        if (value == null || value.length() > 100) return "";
        String term = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFC)
                .strip().toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+", " ");
        // Conservative filter for email, URLs, phone numbers and long numeric identifiers.
        if (term.length() > 100 || !term.matches("[\\p{L}\\p{M}\\p{N} ._+/-]+")
                || term.matches(".*(?:[0-9][ .-]*){7,}.*") || term.contains("http")
                || term.contains("www.")) return "";
        return term;
    }

    private long normalizeId(Long id) {

        return id != null && id > 0
                ? id
                : 0L;
    }

    // =========================================================
    // Page path normalization
    // =========================================================

    private String normalizePath(String value) {

        if (value == null || value.isBlank()) {
            return "/other";
        }

        String normalized = value
                .trim()
                .toLowerCase(Locale.ROOT)
                .split("[?#]", 2)[0];

        while (normalized.length() > 1
                && normalized.endsWith("/")) {

            normalized = normalized.substring(
                    0,
                    normalized.length() - 1
            );
        }

        if (normalized.startsWith("/shop/listing/")
                || normalized.startsWith("/product/")) {

            return "/product";
        }

        if (normalized.startsWith("/category/")
                || normalized.equals("/shop/categories")) {

            return "/category";
        }

        if (normalized.startsWith("/checkout/")) {
            return "/checkout";
        }

        if (normalized.startsWith("/cart/")) {
            return "/cart";
        }

        if (normalized.startsWith("/sell/")) {
            return "/sell";
        }

        if (normalized.startsWith("/register/")) {
            return "/register";
        }

        if (normalized.startsWith("/vip/")) {
            return "/vip";
        }

        return ALLOWED_PATHS.contains(normalized)
                ? normalized
                : "/other";
    }

    // =========================================================
    // Traffic source normalization
    // =========================================================

    private String normalizeSource(String value) {

        if (value == null || value.isBlank()) {
            return "direct";
        }

        String normalized = value
                .trim()
                .toLowerCase(Locale.ROOT);

        return ALLOWED_SOURCES.contains(normalized)
                ? normalized
                : "other";
    }

    // =========================================================
    // Campaign normalization
    // =========================================================

    private String normalizeCampaign(String value) {

        if (value == null || value.isBlank()) {
            return "";
        }

        String normalized = value
                .trim()
                .toLowerCase(Locale.ROOT);

        return CAMPAIGN_PATTERN.matcher(normalized).matches()
                ? normalized
                : "";
    }
}
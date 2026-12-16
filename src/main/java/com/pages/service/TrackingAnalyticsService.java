package com.pages.service;

import com.pages.dto.TrackingAnalyticsDto;
import com.pages.enums.TrackingEvent;
import com.pages.model.TrackingStatistic;
import com.pages.repository.TrackingStatisticRepo;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

@Service
@RequiredArgsConstructor
public class TrackingAnalyticsService {

    private final TrackingStatisticRepo trackingStatisticRepository;

    private static final ZoneId ZONE_ID =
            ZoneId.of("Europe/Warsaw");

    private static final int MAX_REPORTING_DAYS = 365;

    private static final Set<TrackingEvent> PRODUCT_EVENTS = Set.of(
            TrackingEvent.PRODUCT_CLICKED,
            TrackingEvent.PRODUCT_VIEWED,
            TrackingEvent.ADDED_TO_CART,
            TrackingEvent.CHECKOUT_STARTED
    );

    private static final Set<TrackingEvent> CATEGORY_EVENTS = Set.of(
            TrackingEvent.CATEGORY_VIEWED,
            TrackingEvent.PRODUCT_CLICKED,
            TrackingEvent.PRODUCT_VIEWED,
            TrackingEvent.ADDED_TO_CART
    );

    private record CampaignKey(
            String campaign,
            String source
    ) {}

    // =========================================================
    // Main analytics report
    // =========================================================

    @Transactional(readOnly = true)
    public TrackingAnalyticsDto getAnalytics(int days) {

        validateDays(days);

        LocalDate endDate = LocalDate.now(ZONE_ID);

        LocalDate startDate =
                endDate.minusDays(days - 1L);

        List<TrackingStatistic> statistics =
                trackingStatisticRepository
                        .findByTrackingDateBetweenOrderByTrackingDateAsc(
                                startDate,
                                endDate
                        );

        Map<String, Long> totals =
                initializeTotals();

        Map<LocalDate, Map<TrackingEvent, Long>> daily =
                initializeDailyActivity(startDate, endDate);

        Map<String, Map<TrackingEvent, Long>> sources =
                new HashMap<>();

        Map<String, Long> pages =
                new HashMap<>();

        Map<Long, Map<TrackingEvent, Long>> products =
                new HashMap<>();

        Map<Long, Map<TrackingEvent, Long>> categories =
                new HashMap<>();

        Map<String, Map<TrackingEvent, Long>> searches = new HashMap<>();

        Map<CampaignKey, Map<TrackingEvent, Long>> campaigns =
                new HashMap<>();

        // =====================================================
        // Aggregate database records
        // =====================================================

        for (TrackingStatistic statistic : statistics) {

            if (statistic == null
                    || statistic.getEventType() == null
                    || statistic.getTrackingDate() == null
                    || statistic.getEventCount() == null
                    || statistic.getEventCount() <= 0) {

                continue;
            }

            TrackingEvent event = statistic.getEventType();

            if (!event.isBehavioural()) {
                continue;
            }

            long eventCount = statistic.getEventCount();

            LocalDate trackingDate =
                    statistic.getTrackingDate();

            if (trackingDate.isBefore(startDate)
                    || trackingDate.isAfter(endDate)) {

                continue;
            }

            if ((event == TrackingEvent.PRODUCT_SEARCHED || event == TrackingEvent.SEARCH_NO_RESULTS)
                    && statistic.getSearchTerm() != null && !statistic.getSearchTerm().isBlank()) {
                increment(searches, statistic.getSearchTerm(), event, eventCount);
            }

            String source = safeString(
                    statistic.getTrafficSource(),
                    "other"
            );

            String pagePath = safeString(
                    statistic.getPagePath(),
                    "/other"
            );

            String campaign = safeString(
                    statistic.getCampaign(),
                    ""
            );

            Long listingId = statistic.getListingId();

            Long categoryId = statistic.getCategoryId();

            // -------------------------------------------------
            // Total event counts
            // -------------------------------------------------

            totals.merge(
                    event.name(),
                    eventCount,
                    Long::sum
            );

            // -------------------------------------------------
            // Daily activity
            // -------------------------------------------------

            increment(
                    daily,
                    trackingDate,
                    event,
                    eventCount
            );

            // -------------------------------------------------
            // Traffic source performance
            // -------------------------------------------------

            increment(
                    sources,
                    source,
                    event,
                    eventCount
            );

            // -------------------------------------------------
            // Page performance
            // -------------------------------------------------

            if (event == TrackingEvent.PAGE_VIEWED) {

                pages.merge(
                        pagePath,
                        eventCount,
                        Long::sum
                );
            }

            // -------------------------------------------------
            // Product performance
            // -------------------------------------------------

            if (isPositiveId(listingId)
                    && PRODUCT_EVENTS.contains(event)) {

                increment(
                        products,
                        listingId,
                        event,
                        eventCount
                );
            }

            // -------------------------------------------------
            // Category performance
            // -------------------------------------------------

            if (isPositiveId(categoryId)
                    && CATEGORY_EVENTS.contains(event)) {

                increment(
                        categories,
                        categoryId,
                        event,
                        eventCount
                );
            }

            // -------------------------------------------------
            // Campaign performance
            // -------------------------------------------------

            if (!campaign.isBlank()) {

                CampaignKey campaignKey =
                        new CampaignKey(campaign, source);

                increment(
                        campaigns,
                        campaignKey,
                        event,
                        eventCount
                );
            }
        }

        return new TrackingAnalyticsDto(
                startDate,
                endDate,
                totals,
                buildDailyActivity(daily),
                buildTrafficSources(sources),
                buildPagePerformance(pages),
                buildProductPerformance(products),
                buildCategoryPerformance(categories),
                buildCampaignPerformance(campaigns),
                searches.entrySet().stream()
                        .map(e -> new TrackingAnalyticsDto.SearchPerformance(e.getKey(),
                                count(e.getValue(), TrackingEvent.PRODUCT_SEARCHED),
                                count(e.getValue(), TrackingEvent.SEARCH_NO_RESULTS)))
                        .sorted(Comparator.comparingLong(TrackingAnalyticsDto.SearchPerformance::searches)
                                .reversed().thenComparing(TrackingAnalyticsDto.SearchPerformance::searchTerm))
                        .toList()
        );
    }

    // =========================================================
    // Daily activity
    // =========================================================

    private List<TrackingAnalyticsDto.DailyActivity>
    buildDailyActivity(
            Map<LocalDate, Map<TrackingEvent, Long>> daily
    ) {

        return daily.entrySet()
                .stream()
                .map(entry -> {

                    Map<TrackingEvent, Long> events =
                            entry.getValue();

                    return new TrackingAnalyticsDto.DailyActivity(
                            entry.getKey(),

                            count(events, TrackingEvent.PAGE_VIEWED),

                            count(events, TrackingEvent.PRODUCT_VIEWED),

                            count(events, TrackingEvent.PRODUCT_CLICKED),

                            count(events, TrackingEvent.ADDED_TO_CART),

                            count(events, TrackingEvent.CHECKOUT_STARTED)
                    );
                })
                .toList();
    }

    // =========================================================
    // Traffic source performance
    // =========================================================

    private List<TrackingAnalyticsDto.TrafficSource>
    buildTrafficSources(
            Map<String, Map<TrackingEvent, Long>> sources
    ) {

        return sources.entrySet()
                .stream()
                .map(entry -> {

                    Map<TrackingEvent, Long> events =
                            entry.getValue();

                    return new TrackingAnalyticsDto.TrafficSource(
                            entry.getKey(),

                            count(events, TrackingEvent.PAGE_VIEWED),

                            count(events, TrackingEvent.PRODUCT_VIEWED),

                            count(events, TrackingEvent.SELL_CLICKED),

                            count(events, TrackingEvent.REGISTRATION_STARTED),



                            count(events, TrackingEvent.ADDED_TO_CART),

                            count(events, TrackingEvent.CHECKOUT_STARTED)
                    );
                })
                .sorted(
                        Comparator.comparingLong(
                                        TrackingAnalyticsDto.TrafficSource::pageViews
                                )
                                .reversed()
                                .thenComparing(
                                        TrackingAnalyticsDto.TrafficSource::source
                                )
                )
                .toList();
    }

    // =========================================================
    // Page performance
    // =========================================================

    private List<TrackingAnalyticsDto.PagePerformance>
    buildPagePerformance(
            Map<String, Long> pages
    ) {

        return pages.entrySet()
                .stream()
                .map(entry ->
                        new TrackingAnalyticsDto.PagePerformance(
                                entry.getKey(),
                                entry.getValue()
                        )
                )
                .sorted(
                        Comparator.comparingLong(
                                        TrackingAnalyticsDto.PagePerformance::pageViews
                                )
                                .reversed()
                                .thenComparing(
                                        TrackingAnalyticsDto.PagePerformance::pagePath
                                )
                )
                .toList();
    }

    // =========================================================
    // Product performance
    // =========================================================

    private List<TrackingAnalyticsDto.ProductPerformance>
    buildProductPerformance(
            Map<Long, Map<TrackingEvent, Long>> products
    ) {

        return products.entrySet()
                .stream()
                .map(entry -> {

                    Map<TrackingEvent, Long> events =
                            entry.getValue();

                    return new TrackingAnalyticsDto.ProductPerformance(
                            entry.getKey(),

                            count(events, TrackingEvent.PRODUCT_CLICKED),

                            count(events, TrackingEvent.PRODUCT_VIEWED),

                            count(events, TrackingEvent.ADDED_TO_CART),

                            count(events, TrackingEvent.CHECKOUT_STARTED)
                    );
                })
                .sorted(
                        Comparator.comparingLong(
                                        TrackingAnalyticsDto.ProductPerformance::views
                                )
                                .reversed()
                                .thenComparingLong(
                                        TrackingAnalyticsDto.ProductPerformance::listingId
                                )
                )
                .toList();
    }

    // =========================================================
    // Category performance
    // =========================================================

    private List<TrackingAnalyticsDto.CategoryPerformance>
    buildCategoryPerformance(
            Map<Long, Map<TrackingEvent, Long>> categories
    ) {

        return categories.entrySet()
                .stream()
                .map(entry -> {

                    Map<TrackingEvent, Long> events =
                            entry.getValue();

                    return new TrackingAnalyticsDto.CategoryPerformance(
                            entry.getKey(),

                            count(events, TrackingEvent.CATEGORY_VIEWED),

                            count(events, TrackingEvent.PRODUCT_CLICKED),

                            count(events, TrackingEvent.PRODUCT_VIEWED),

                            count(events, TrackingEvent.ADDED_TO_CART)
                    );
                })
                .sorted(
                        Comparator.comparingLong(
                                        TrackingAnalyticsDto.CategoryPerformance::views
                                )
                                .reversed()
                                .thenComparingLong(
                                        TrackingAnalyticsDto.CategoryPerformance::categoryId
                                )
                )
                .toList();
    }

    // =========================================================
    // Campaign performance
    // =========================================================

    private List<TrackingAnalyticsDto.CampaignPerformance>
    buildCampaignPerformance(
            Map<CampaignKey, Map<TrackingEvent, Long>> campaigns
    ) {

        return campaigns.entrySet()
                .stream()
                .map(entry -> {

                    CampaignKey key = entry.getKey();

                    Map<TrackingEvent, Long> events =
                            entry.getValue();

                    return new TrackingAnalyticsDto.CampaignPerformance(
                            key.campaign(),
                            key.source(),

                            count(events, TrackingEvent.PAGE_VIEWED),

                            count(events, TrackingEvent.PRODUCT_VIEWED),

                            count(events, TrackingEvent.PRODUCT_CLICKED),

                            count(events, TrackingEvent.SELL_CLICKED),

                            count(events, TrackingEvent.REGISTRATION_STARTED),


                            count(events, TrackingEvent.LISTING_STARTED),


                            count(events, TrackingEvent.ADDED_TO_CART),

                            count(events, TrackingEvent.CHECKOUT_STARTED)
                    );
                })
                .sorted(
                        Comparator.comparingLong(
                                        TrackingAnalyticsDto.CampaignPerformance::pageViews
                                )
                                .reversed()
                                .thenComparing(
                                        TrackingAnalyticsDto.CampaignPerformance::campaign
                                )
                                .thenComparing(
                                        TrackingAnalyticsDto.CampaignPerformance::source
                                )
                )
                .toList();
    }

    // =========================================================
    // Initialize totals
    // =========================================================

    private Map<String, Long> initializeTotals() {

        Map<String, Long> totals =
                new LinkedHashMap<>();

        for (TrackingEvent event : TrackingEvent.values()) {
            if (!event.isBehavioural()) {
                continue;
            }

            totals.put(
                    event.name(),
                    0L
            );
        }

        return totals;
    }

    // =========================================================
    // Initialize reporting dates
    // =========================================================

    private Map<LocalDate, Map<TrackingEvent, Long>>
    initializeDailyActivity(
            LocalDate startDate,
            LocalDate endDate
    ) {

        Map<LocalDate, Map<TrackingEvent, Long>> daily =
                new TreeMap<>();

        for (LocalDate date = startDate;
             !date.isAfter(endDate);
             date = date.plusDays(1)) {

            daily.put(
                    date,
                    new EnumMap<>(TrackingEvent.class)
            );
        }

        return daily;
    }

    // =========================================================
    // Generic event aggregation
    // =========================================================

    private <K> void increment(
            Map<K, Map<TrackingEvent, Long>> target,
            K key,
            TrackingEvent event,
            long eventCount
    ) {

        target.computeIfAbsent(
                key,
                ignored -> new EnumMap<>(TrackingEvent.class)
        ).merge(
                event,
                eventCount,
                Long::sum
        );
    }

    // =========================================================
    // Utility methods
    // =========================================================

    private long count(
            Map<TrackingEvent, Long> events,
            TrackingEvent event
    ) {

        return events.getOrDefault(event, 0L);
    }

    private boolean isPositiveId(Long id) {

        return id != null && id > 0;
    }

    private String safeString(
            String value,
            String defaultValue
    ) {

        return value == null || value.isBlank()
                ? defaultValue
                : value.trim();
    }

    private void validateDays(int days) {

        if (days < 1 || days > MAX_REPORTING_DAYS) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Days must be between 1 and 365."
            );
        }
    }
}
package com.pages.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record TrackingAnalyticsDto(

        LocalDate startDate,
        LocalDate endDate,

        Map<String, Long> totals,

        List<DailyActivity> dailyActivity,
        List<TrafficSource> trafficSources,
        List<PagePerformance> pages,
        List<ProductPerformance> products,
        List<CategoryPerformance> categories,
        List<CampaignPerformance> campaigns,
        List<SearchPerformance> searches

) {

    public record SearchPerformance(String searchTerm, long searches, long noResults) {}

    public record DailyActivity(
            LocalDate date,
            long pageViews,
            long productViews,
            long productClicks,
            long cartAdditions,
            long checkoutStarts
    ) {}

    public record TrafficSource(
            String source,
            long pageViews,
            long productViews,
            long sellClicks,
            long registrationStarts,


            long cartAdditions,
            long checkoutStarts
    ) {}

    public record PagePerformance(
            String pagePath,
            long pageViews
    ) {}

    public record ProductPerformance(
            long listingId,
            long clicks,
            long views,
            long cartAdditions,
            long checkoutStarts
    ) {}

    public record CategoryPerformance(
            long categoryId,
            long views,
            long productClicks,
            long productViews,
            long cartAdditions
    ) {}

    public record CampaignPerformance(
            String campaign,
            String source,
            long pageViews,
            long productViews,
            long productClicks,
            long sellClicks,
            long registrationStarts,

            long listingStarts,

            long cartAdditions,
            long checkoutStarts
    ) {}
}
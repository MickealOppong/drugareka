package com.pages.repository;

import com.pages.model.TrackingStatistic;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface TrackingStatisticRepo
        extends JpaRepository<TrackingStatistic, Long> {

    @Modifying
    @Query(value = """
        INSERT INTO tracking_statistics (
            tracking_date,
            event_type,
            page_path,
            traffic_source,
            campaign,
            listing_id,
            category_id,
            search_term,
            event_count
        )
        VALUES (
            :date,
            :event,
            :path,
            :source,
            :campaign,
            :listingId,
            :categoryId,
            :searchTerm,
            1
        )
        ON DUPLICATE KEY UPDATE
            event_count = event_count + 1
        """, nativeQuery = true)
    void incrementEvent(
            @Param("date") LocalDate date,
            @Param("event") String event,
            @Param("path") String path,
            @Param("source") String source,
            @Param("campaign") String campaign,
            @Param("listingId") Long listingId,
            @Param("categoryId") Long categoryId,
            @Param("searchTerm") String searchTerm
    );

    List<TrackingStatistic>
    findByTrackingDateBetweenOrderByTrackingDateAsc(
            LocalDate startDate,
            LocalDate endDate
    );
}
package com.pages.model;

import com.pages.enums.TrackingEvent;

import com.pages.util.LogEntity;
import jakarta.persistence.*;

import lombok.*;

import java.time.LocalDate;

@Entity
@Table(
        name = "tracking_statistics",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_tracking_statistics",
                        columnNames = {
                                "tracking_date",
                                "event_type",
                                "page_path",
                                "traffic_source",
                                "campaign",
                                "listing_id",
                                "category_id",
                                "search_term"
                        }
                )
        }
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TrackingStatistic extends LogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(
            name = "tracking_date",
            nullable = false
    )
    private LocalDate trackingDate;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "event_type",
            nullable = false,
            length = 50
    )
    private TrackingEvent eventType;

    @Builder.Default
    @Column(
            name = "page_path",
            nullable = false,
            length = 255
    )
    private String pagePath = "/other";

    @Builder.Default
    @Column(
            name = "traffic_source",
            nullable = false,
            length = 100
    )
    private String trafficSource = "direct";

    @Builder.Default
    @Column(
            name = "campaign",
            nullable = false,
            length = 100
    )
    private String campaign = "";

    @Builder.Default
    @Column(
            name = "listing_id",
            nullable = false
    )
    private Long listingId = 0L;

    @Builder.Default
    @Column(
            name = "category_id",
            nullable = false
    )
    private Long categoryId = 0L;

    @Builder.Default
    @Column(
            name = "event_count",
            nullable = false
    )
    private Long eventCount = 0L;

    @Builder.Default
    @Column(name = "search_term", nullable = false, length = 100)
    private String searchTerm = "";
}
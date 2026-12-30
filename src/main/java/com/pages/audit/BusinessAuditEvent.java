
package com.pages.audit;

import com.pages.util.LogEntity;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Entity
@Getter
@AllArgsConstructor
@Table(
        name = "business_audit_events",
        indexes = {
                @Index(
                        name = "idx_audit_aggregate",
                        columnList = "aggregate_type, aggregate_id, created_at"
                ),
                @Index(
                        name = "idx_audit_correlation",
                        columnList = "correlation_id"
                ),
                @Index(
                        name = "idx_audit_actor",
                        columnList = "actor_id, created_at"
                )
        },
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_audit_provider_event",
                        columnNames = {"provider", "provider_event_id"}
                )
        }
)
public class BusinessAuditEvent extends LogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /*
     * Business entity type:
     * PAYMENT, ORDER, SHIPMENT, RETURN_SHIPMENT,
     * REFUND, PAYOUT, COMPLAINT, LISTING, USER.
     */
    @Column(
            name = "aggregate_type",
            nullable = false,
            length = 60,
            updatable = false
    )
    private String aggregateType;

    /*
     * ID of the associated business record.
     * String supports Long, UUID and String identifiers.
     */
    @Column(
            name = "aggregate_id",
            nullable = false,
            length = 128,
            updatable = false
    )
    private String aggregateId;

    /*
     * What happened:
     * PAYMENT_SUCCEEDED, RETURN_RECEIVED,
     * SHIPMENT_DELIVERED, etc.
     */
    @Column(
            name = "event_type",
            nullable = false,
            length = 100,
            updatable = false
    )
    private String eventType;

    @Column(
            name = "previous_value",
            columnDefinition = "TEXT",
            updatable = false
    )
    private String previousValue;

    @Column(
            name = "new_value",
            columnDefinition = "TEXT",
            updatable = false
    )
    private String newValue;

    /*
     * User ID of the person who performed the action.
     * Null for some system/provider events.
     */
    @Column(
            name = "actor_id",
            length = 128,
            updatable = false
    )
    private String actorId;

    /*
     * BUYER, SELLER, ADMIN, SYSTEM, STRIPE, PAYU.
     */
    @Column(
            name = "actor_role",
            nullable = false,
            length = 40,
            updatable = false
    )
    private String actorRole;

    /*
     * WEB, MOBILE, API, STRIPE_WEBHOOK,
     * PAYU_WEBHOOK, ADMIN, SYSTEM.
     */
    @Column(
            name = "source",
            nullable = false,
            length = 40,
            updatable = false
    )
    private String source;

    @Column(
            name = "description",
            length = 1000,
            updatable = false
    )
    private String description;

    /*
     * Additional event-specific information.
     * Stored as JSON text to avoid creating a separate
     * database column for every business process.
     */
    @Lob
    @Column(
            name = "metadata_json",
            columnDefinition = "LONGTEXT",
            updatable = false
    )
    private String metadataJson;

    /*
     * Connects related events across different aggregates.
     * Example: an order number linking payment, order,
     * shipment and refund events.
     */
    @Column(
            name = "correlation_id",
            length = 128,
            updatable = false
    )
    private String correlationId;

    /*
     * External payment provider, when applicable.
     */
    @Column(
            name = "provider",
            length = 40,
            updatable = false
    )
    private String provider;

    /*
     * Stripe/PayU webhook event ID.
     * Used for duplicate event protection.
     */
    @Column(
            name = "provider_event_id",
            length = 255,
            updatable = false
    )
    private String providerEventId;


    protected BusinessAuditEvent() {
    }

    public BusinessAuditEvent(
            String aggregateType,
            String aggregateId,
            String eventType,
            String previousValue,
            String newValue,
            String actorId,
            String actorRole,
            String source,
            String description,
            String metadataJson,
            String correlationId,
            String provider,
            String providerEventId
    ) {
        this.aggregateType = aggregateType;
        this.aggregateId = aggregateId;
        this.eventType = eventType;
        this.previousValue = previousValue;
        this.newValue = newValue;
        this.actorId = actorId;
        this.actorRole = actorRole;
        this.source = source;
        this.description = description;
        this.metadataJson = metadataJson;
        this.correlationId = correlationId;
        this.provider = provider;
        this.providerEventId = providerEventId;
    }

}

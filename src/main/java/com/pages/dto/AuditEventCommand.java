
package com.pages.dto;

import com.pages.enums.AuditSource;

public record AuditEventCommand(

        // The business entity being tracked: ORDER, PAYMENT, SHIPMENT, etc.
        String aggregateType,

        // The ID of that business entity.
        String aggregateId,

        // The action that occurred: PAYMENT_COMPLETED, RETURN_APPROVED, etc.
        String eventType,

        // Previous and new values when tracking a state change.
        String previousValue,

        String newValue,

        // Origin of the event.
        AuditSource source,

        // Human-readable description of what happened.
        String description,

        // Additional structured information serialized as JSON.
        Object metadata,

        // Links related events across different business entities.
        String correlationId,

        // External payment provider, for example STRIPE or PAYU.
        String provider,

        // Unique event ID supplied by the external provider.
        String providerEventId

) {

    public AuditEventCommand {

        if (aggregateType == null || aggregateType.isBlank()) {
            throw new IllegalArgumentException(
                    "Aggregate type is required."
            );
        }

        if (aggregateId == null || aggregateId.isBlank()) {
            throw new IllegalArgumentException(
                    "Aggregate ID is required."
            );
        }

        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException(
                    "Event type is required."
            );
        }

        if (source == null) {
            throw new IllegalArgumentException(
                    "Audit source is required."
            );
        }

        aggregateType = aggregateType.trim();
        aggregateId = aggregateId.trim();
        eventType = eventType.trim();
    }
}

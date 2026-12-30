package com.pages.dto;

import com.pages.audit.BusinessAuditEvent;

import java.time.Instant;

public record BusinessAuditEventResponse(

        Long id,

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

        String providerEventId,

        Instant createdAt

) {

    public static BusinessAuditEventResponse from(
            BusinessAuditEvent event
    ) {

        return new BusinessAuditEventResponse(
                event.getId(),
                event.getAggregateType(),
                event.getAggregateId(),
                event.getEventType(),
                event.getPreviousValue(),
                event.getNewValue(),
                event.getActorId(),
                event.getActorRole(),
                event.getSource(),
                event.getDescription(),
                event.getMetadataJson(),
                event.getCorrelationId(),
                event.getProvider(),
                event.getProviderEventId(),
                event.getCreatedAt()
        );
    }
}



package com.pages.audit;

import com.pages.dto.AuditEventCommand;
import com.pages.repository.BusinessAuditRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.util.Locale;

@Service
@RequiredArgsConstructor
public class BusinessAuditService {

    private final BusinessAuditRepo auditRepository;
    private final AuditActorProvider auditActorProvider;
    private final ObjectMapper objectMapper;

    /**
     * Records an event using the currently authenticated actor.
     *
     * Intended for normal authenticated API operations.
     */
    @Transactional
    public BusinessAuditEvent record(AuditEventCommand command) {

        AuditActor actor = auditActorProvider.getCurrentActor();

        return record(command, actor);
    }

    /**
     * Records an event using an explicitly identified actor.
     *
     * Intended for:
     * - Verified Stripe webhooks.
     * - Verified PayU notifications.
     * - Scheduled system operations.
     * - Operations authorized through validated business tokens.
     *
     * The caller is responsible for establishing the actor's identity
     * from a trusted server-side source.
     */
    @Transactional
    public BusinessAuditEvent record(
            AuditEventCommand command,
            AuditActor actor
    ) {

        validate(command);
        validateActor(actor);

        String metadataJson = serializeMetadata(command.metadata());

        String aggregateType = normalize(command.aggregateType());
        String eventType = normalize(command.eventType());

        String provider = normalizeOptional(command.provider());

        // Provider event IDs are opaque external identifiers.
        // Trim whitespace, but preserve their original case.
        String providerEventId = normalizeIdentifier(
                command.providerEventId()
        );

        /**
         * Fast duplicate check for external provider events.
         *
         * The database unique constraint remains the final
         * protection against concurrent duplicate inserts.
         */
        if (StringUtils.hasText(provider)
                && StringUtils.hasText(providerEventId)
                && auditRepository.existsByProviderAndProviderEventId(
                provider,
                providerEventId
        )) {

            return null;
        }

        BusinessAuditEvent event = new BusinessAuditEvent(
                aggregateType,
                command.aggregateId().trim(),
                eventType,
                command.previousValue(),
                command.newValue(),
                actor.actorId(),
                actor.actorRole(),
                command.source().name(),
                command.description(),
                metadataJson,
                command.correlationId(),
                provider,
                providerEventId
        );

        return auditRepository.save(event);
    }

    private void validate(AuditEventCommand command) {

        if (command == null) {
            throw new IllegalArgumentException(
                    "Audit event command cannot be null."
            );
        }

        requireText(command.aggregateType(), "aggregateType");
        requireText(command.aggregateId(), "aggregateId");
        requireText(command.eventType(), "eventType");

        requireText(
                command.source() == null
                        ? null
                        : command.source().name(),
                "source"
        );

        checkLength(command.aggregateType(), 60, "aggregateType");
        checkLength(command.aggregateId(), 128, "aggregateId");
        checkLength(command.eventType(), 100, "eventType");
        checkLength(command.description(), 1000, "description");
        checkLength(command.correlationId(), 128, "correlationId");
        checkLength(command.provider(), 40, "provider");
        checkLength(command.providerEventId(), 255, "providerEventId");
    }

    private void validateActor(AuditActor actor) {

        if (actor == null) {
            throw new IllegalArgumentException(
                    "Audit actor cannot be null."
            );
        }

        requireText(actor.actorId(), "actorId");
        requireText(actor.actorRole(), "actorRole");
    }

    private String serializeMetadata(Object metadata) {

        if (metadata == null) {
            return null;
        }

        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Unable to serialize audit event metadata.",
                    exception
            );
        }
    }

    private String normalize(String value) {
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private String normalizeOptional(String value) {
        return StringUtils.hasText(value)
                ? value.trim().toUpperCase(Locale.ROOT)
                : null;
    }

    private String normalizeIdentifier(String value) {
        return StringUtils.hasText(value)
                ? value.trim()
                : null;
    }

    private void requireText(String value, String field) {

        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException(
                    "Audit event " + field + " is required."
            );
        }
    }

    private void checkLength(
            String value,
            int maximum,
            String field
    ) {

        if (value != null && value.length() > maximum) {
            throw new IllegalArgumentException(
                    "Audit event " + field
                            + " cannot exceed " + maximum + " characters."
            );
        }
    }
}

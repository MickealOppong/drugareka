package com.pages.dto;

import java.util.Map;

public record AuditMetadata(

        // Business reference, such as an order number.
        String reference,

        // Explanation of why the action occurred.
        String reason,

        // Additional information relevant to this event.
        Map<String, Object> details

) {

    public AuditMetadata {

        if (reference != null) {
            reference = reference.trim();
        }

        if (reason != null) {
            reason = reason.trim();
        }

        details = details == null
                ? Map.of()
                : Map.copyOf(details);
    }

    public static AuditMetadata empty() {
        return new AuditMetadata(
                null,
                null,
                Map.of()
        );
    }
}


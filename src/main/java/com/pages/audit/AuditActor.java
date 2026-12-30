
package com.pages.audit;

public record AuditActor(
        String actorId,
        String actorRole
) {

    public AuditActor {
        if (actorId == null || actorId.isBlank()) {
            throw new IllegalArgumentException(
                    "Audit actor ID is required."
            );
        }

        if (actorRole == null || actorRole.isBlank()) {
            throw new IllegalArgumentException(
                    "Audit actor role is required."
            );
        }

        actorId = actorId.trim();
        actorRole = actorRole.trim().toUpperCase();
    }
}

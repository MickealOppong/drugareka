
package com.pages.audit;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.List;

@Component
public class AuditActorProvider {

    public AuditActor getCurrentActor() {

        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof Jwt jwt)) {

            throw new IllegalStateException(
                    "Cannot record audit event: authenticated JWT not found."
            );
        }

        String actorId = jwt.getSubject();

        if (!StringUtils.hasText(actorId)) {
            throw new IllegalStateException(
                    "Cannot record audit event: JWT subject is missing."
            );
        }

        String actorRole = resolveRole(jwt, authentication);

        return new AuditActor(actorId, actorRole);
    }

    private String resolveRole(
            Jwt jwt,
            Authentication authentication
    ) {

        List<String> roles = jwt.getClaimAsStringList("ROLE");

        if (roles != null) {
            if (containsRole(roles, "ROLE_ADMIN", "ADMIN")) {
                return "ADMIN";
            }

            if (containsRole(roles, "ROLE_SELLER", "SELLER")) {
                return "SELLER";
            }

            if (containsRole(roles, "ROLE_BUYER", "BUYER")) {
                return "BUYER";
            }
        }

        Collection<? extends GrantedAuthority> authorities =
                authentication.getAuthorities();

        for (GrantedAuthority authority : authorities) {

            String role = authority.getAuthority();

            if ("ROLE_ADMIN".equals(role) || "ADMIN".equals(role)) {
                return "ADMIN";
            }

            if ("ROLE_SELLER".equals(role) || "SELLER".equals(role)) {
                return "SELLER";
            }

            if ("ROLE_BUYER".equals(role) || "BUYER".equals(role)) {
                return "BUYER";
            }
        }

        throw new IllegalStateException(
                "Cannot record audit event: authenticated user role is missing or unsupported."
        );
    }

    private boolean containsRole(
            List<String> roles,
            String expectedRole,
            String alternativeRole
    ) {
        return roles.stream().anyMatch(role ->
                expectedRole.equalsIgnoreCase(role)
                        || alternativeRole.equalsIgnoreCase(role)
        );
    }
}

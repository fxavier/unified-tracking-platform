package com.utp.organization.internal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

import com.utp.audit.Audit;
import com.utp.organization.CurrentMember;
import com.utp.organization.Tenant;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;

/** Decides which organization a request is for, and replaces the token's authorities with the member's permissions. */
class TenantFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Organization-Id";

    private final OrganizationService organizations;
    private final Audit audit;
    private final HandlerExceptionResolver errors;

    TenantFilter(OrganizationService organizations, Audit audit, HandlerExceptionResolver errors) {
        this.organizations = organizations;
        this.audit = audit;
        this.errors = errors;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        var path = request.getServletPath();
        return !path.startsWith("/api/v1/") || path.startsWith("/api/v1/platform/")
                || path.startsWith("/api/v1/downloads/") || path.equals("/api/v1/me");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
            chain.doFilter(request, response);
            return;
        }
        UUID organizationId;
        OrganizationService.Membership membership;
        var jwt = token.getToken();
        var userId = UUID.fromString(jwt.getSubject());
        try {
            organizationId = selectedOrganization(request, jwt, userId);
            membership = organizations.membership(organizationId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member of this organization"));
            if (membership.organization().status().equals("SUSPENDED")) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "This organization is suspended because of a missing payment. Contact UTP to restore access.");
            }
        } catch (ResponseStatusException e) {
            errors.resolveException(request, response, null, e);
            return;
        }

        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt,
                AuthorityUtils.createAuthorityList(membership.role().permissions())));
        SecurityContextHolder.setContext(context);
        var member = new CurrentMember(userId, membership.role(), membership.allEntities());
        try {
            Tenant.runAs(organizationId, () -> member.run(() -> {
                try {
                    chain.doFilter(request, response);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                } catch (ServletException e) {
                    throw new WrappedServletException(e);
                }
            }));
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } catch (WrappedServletException e) {
            throw (ServletException) e.getCause();
        }
    }

    private UUID selectedOrganization(HttpServletRequest request, Jwt jwt, UUID userId) {
        var mine = TokenClaims.organizations(jwt);
        var header = request.getHeader(HEADER);
        if (header == null) {
            if (mine.size() == 1) {
                return mine.getFirst();
            }
            throw new ResponseStatusException(mine.isEmpty() ? HttpStatus.FORBIDDEN : HttpStatus.BAD_REQUEST,
                    mine.isEmpty() ? "Not a member of any organization" : "Choose an organization with " + HEADER);
        }
        UUID requested;
        try {
            requested = UUID.fromString(header);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, HEADER + " is not valid");
        }
        if (!mine.contains(requested)) {
            // Recorded in the person's own organization, whose administrator can act on it.
            mine.stream().findFirst().ifPresent(own -> Tenant.runAs(own,
                    () -> audit.record(own, userId, "ORGANIZATION_ACCESS_REFUSED")));
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member of this organization");
        }
        return requested;
    }

    private static final class WrappedServletException extends RuntimeException {
        WrappedServletException(ServletException cause) {
            super(cause);
        }
    }
}

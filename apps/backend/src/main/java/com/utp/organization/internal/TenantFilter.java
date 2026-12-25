package com.utp.organization.internal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.UUID;

import com.utp.audit.Audit;
import com.utp.organization.CurrentMember;
import com.utp.organization.Organizations;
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
    private final Organizations members;
    private final SupportAccess support;
    private final Audit audit;
    private final HandlerExceptionResolver errors;

    TenantFilter(OrganizationService organizations, Organizations members, SupportAccess support, Audit audit, HandlerExceptionResolver errors) {
        this.organizations = organizations;
        this.members = members;
        this.support = support;
        this.audit = audit;
        this.errors = errors;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        var path = request.getServletPath();
        return !path.startsWith("/api/v1/") || path.startsWith("/api/v1/platform/")
                || path.startsWith("/api/v1/downloads/") || path.startsWith("/api/v1/invitations/")
                || path.equals("/api/v1/me");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
            chain.doFilter(request, response);
            return;
        }
        UUID organizationId;
        CurrentMember person;
        var jwt = token.getToken();
        var userId = UUID.fromString(jwt.getSubject());
        try {
            organizationId = selectedOrganization(request, jwt, userId);
            person = TokenClaims.organizations(jwt).contains(organizationId) ? member(organizationId, userId)
                    : supporter(organizationId, userId, request);
        } catch (ResponseStatusException e) {
            errors.resolveException(request, response, null, e);
            return;
        }

        // The role of UTP's staff makes the audit record name them as staff and not as a member.
        var authorities = new HashSet<>(AuthorityUtils.createAuthorityList(person.permissions()));
        if (!TokenClaims.organizations(jwt).contains(organizationId)) {
            authorities.addAll(token.getAuthorities());
        }
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt, authorities));
        SecurityContextHolder.setContext(context);
        try {
            Tenant.runAs(organizationId, () -> person.run(() -> {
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

    private CurrentMember member(UUID organizationId, UUID userId) {
        var member = Tenant.callAs(organizationId, () -> members.member(userId))
                .orElseThrow(TenantFilter::notAMember);
        requireNotSuspended(organizationId);
        return member;
    }

    /** The only way into an organization that the token does not name (ADR-0020). */
    private CurrentMember supporter(UUID organizationId, UUID userId, HttpServletRequest request) {
        Tenant.runAs(organizationId, () -> {
            if (support.until().isEmpty()) {
                throw notAMember();
            }
            // First, because a refused request is not a view.
            requireNotSuspended(organizationId);
            support.view(userId, request.getMethod(), request.getServletPath());
        });
        return new CurrentMember(userId, SupportAccess.PERMISSIONS, true);
    }

    private void requireNotSuspended(UUID organizationId) {
        if (organizations.isSuspended(organizationId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "This organization is suspended because of a missing payment. Contact UTP to restore access.");
        }
    }

    private static ResponseStatusException notAMember() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "Not a member of this organization");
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
        if (!mine.contains(requested) && !TokenClaims.isPlatformAdministrator(jwt)) {
            // Recorded in the person's own organization, whose administrator can act on it.
            // One that has only invited them must not learn who they are.
            mine.stream().filter(own -> organizations.membership(own, userId).isPresent()).findFirst().ifPresent(own -> Tenant.runAs(own,
                    () -> audit.record(own, userId, "ORGANIZATION_ACCESS_REFUSED")));
            throw notAMember();
        }
        return requested;
    }

    private static final class WrappedServletException extends RuntimeException {
        WrappedServletException(ServletException cause) {
            super(cause);
        }
    }
}

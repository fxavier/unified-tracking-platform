package com.utp.organization.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

import com.utp.audit.Audit;
import com.utp.audit.Removal;
import com.utp.audit.Removals;
import com.utp.audit.RepeatableRemoval;
import com.utp.organization.CurrentMember;
import com.utp.organization.IdentityProvider;
import com.utp.organization.MemberAccess;
import com.utp.organization.Role;
import com.utp.organization.Tenant;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class OrganizationService implements RepeatableRemoval {

    record Membership(OrganizationView organization, Role role, boolean allEntities) {
    }

    /** All that UTP's staff see of an organization by default (ADR-0020). They need the time zone to state periods. */
    record PlatformView(UUID id, String name, String timeZone, String status, long memberCount) {
    }

    private static final String KIND = "ORGANIZATION";

    /** The suspensions as PostgreSQL writes them. */
    record State(String suspendedAt, String pastSuspensions, int retentionDays) {
    }

    private final SupportAccess support;
    private final MemberAccess access;
    private final Removals removals;
    private final Invitations invitations;
    private final OrganizationRepository organizations;
    private final MemberRepository members;
    private final IdentityProvider identities;
    private final Audit audit;
    private final TransactionTemplate transaction;
    private final JdbcClient jdbc;
    private final Clock clock;
    private final ReentrantLock renaming = new ReentrantLock();

    OrganizationService(SupportAccess support, Invitations invitations, OrganizationRepository organizations, MemberRepository members, IdentityProvider identities,
            Audit audit, TransactionTemplate transaction, JdbcClient jdbc, Clock clock, MemberAccess access, Removals removals) {
        this.access = access;
        this.removals = removals;
        this.jdbc = jdbc;
        this.support = support;
        this.invitations = invitations;
        this.organizations = organizations;
        this.members = members;
        this.identities = identities;
        this.audit = audit;
        this.transaction = transaction;
        this.clock = clock;
    }

    OrganizationView create(UUID actor, String name, ZoneId timeZone, String email, String firstName, String lastName) {
        var id = identities.createOrganization(name);
        try {
            return Tenant.callAs(id, () -> {
                var invitation = invitations.send(name, email, firstName, lastName, Role.ADMIN, true);
                return transaction.execute(status -> {
                    var organization = organizations.saveAndFlush(new Organization(id, name, timeZone, clock.instant()));
                    invitations.save(invitation);
                    audit.record(id, actor, "ORGANIZATION_CREATED");
                    return organization.toView();
                });
            });
        } catch (RuntimeException e) {
            // The two systems share no transaction, so undo the first step by hand.
            identities.deleteOrganization(id);
            throw e;
        }
    }

    /**
     * Invites someone else, or the same person again, as the first administrator. Once an organization has members, only
     * these decide who joins (ADR-0020).
     */
    void inviteAdministrator(UUID actor, UUID id, String email, String firstName, String lastName) {
        Tenant.runAs(id, () -> {
            var name = transaction.execute(status -> {
                requireNoMembers();
                return organizations.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)).toView().name();
            });
            var invitation = invitations.send(name, email, firstName, lastName, Role.ADMIN, true);
            var replaced = transaction.execute(status -> {
                access.lock();
                requireNoMembers();
                var others = members.findByInvitedUntilIsNotNull().stream()
                        .filter(member -> !member.getInvitedPersonId().equals(invitation.personId())).toList();
                members.deleteAll(others);
                members.flush();
                others.forEach(other -> access.record(other.getInvitedPersonId()));
                invitations.save(invitation);
                audit.record(id, actor, "MEMBER_INVITED");
                return others.stream().map(Member::getInvitedPersonId).toList();
            });
            replaced.forEach(person -> identities.removeFromOrganization(id, person));
        });
    }

    private void requireNoMembers() {
        if (members.countByInvitedUntilIsNull() > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The organization has members already");
        }
    }

    // ponytail: a few queries for each organization. Keep the count on the organization when there are hundreds.
    List<PlatformView> all() {
        return everyOrganization().stream().map(organization -> Tenant.callAs(organization.id(), () -> new PlatformView(
                organization.id(), organization.name(), organization.timeZone(), organization.status(),
                transaction.execute(status -> members.countByInvitedUntilIsNull())))).toList();
    }

    /** Those that UTP's staff may look at now. */
    List<OrganizationView> supported() {
        return everyOrganization().stream().filter(organization -> organization.status().equals("ACTIVE")
                && Tenant.callAs(organization.id(), support::until).isPresent()).toList();
    }

    private List<OrganizationView> everyOrganization() {
        return transaction.execute(status ->
                organizations.findAllByOrderByName().stream().map(Organization::toView).toList());
    }

    boolean isSuspended(UUID id) {
        return transaction.execute(status -> organizations.findById(id)).orElseThrow().toView().status().equals("SUSPENDED");
    }

    OrganizationView current() {
        return transaction.execute(status -> organizations.findById(Tenant.id()).orElseThrow().toView());
    }

    OrganizationView update(String name, ZoneId timeZone, Integer retentionDays) {
        // Before the lock, so that a slow rename does not hold up the other settings of others.
        if (name == null || name.equals(current().name())) {
            return save(null, timeZone, retentionDays);
        }
        // Two renames at once could otherwise leave one name here and the other in Keycloak.
        // ponytail: one lock for all organizations in this process. Lock per organization in the database when the
        // backend runs more than once.
        renaming.lock();
        try {
            // First, because only Keycloak knows whether the name is free.
            identities.renameOrganization(Tenant.id(), name);
            return save(name, timeZone, retentionDays);
        } catch (RuntimeException e) {
            matchKeycloak(e);
            throw e;
        } finally {
            renaming.unlock();
        }
    }

    /**
     * Gives Keycloak the name that UTP has now: usually the old one, but the new one when it was stored and only the
     * confirmation was lost. If this fails too, both have the new name or trying the same rename again repairs it.
     */
    private void matchKeycloak(RuntimeException cause) {
        try {
            identities.renameOrganization(Tenant.id(), current().name());
        } catch (RuntimeException e) {
            cause.addSuppressed(e);
        }
    }

    private OrganizationView save(String name, ZoneId timeZone, Integer retentionDays) {
        return transaction.execute(status -> {
            // Before reading, or a suspension that is just being stored would be missing in the state recorded below.
            access.lock();
            var organization = organizations.findById(Tenant.id()).orElseThrow();
            organization.update(name, timeZone, retentionDays);
            organizations.flush();
            recordState(Tenant.id());
            audit.record(Tenant.id(), CurrentMember.get().userId(), "ORGANIZATION_UPDATED");
            return organization.toView();
        });
    }

    void suspend(UUID actor, UUID id) {
        change(actor, id, "ORGANIZATION_SUSPENDED", "UPDATE organization SET suspended_at = :now WHERE id = :id AND suspended_at IS NULL");
    }

    void reactivate(UUID actor, UUID id) {
        change(actor, id, "ORGANIZATION_REACTIVATED", """
                UPDATE organization SET suspended_at = NULL,
                    past_suspensions = past_suspensions + tstzmultirange(tstzrange(suspended_at, greatest(suspended_at, :now)))
                WHERE id = :id AND suspended_at IS NOT NULL
                """);
    }

    private void change(UUID actor, UUID id, String action, String statement) {
        Tenant.runAs(id, () -> transaction.executeWithoutResult(status -> {
            if (!organizations.existsById(id)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            // Doing it twice changes nothing.
            if (jdbc.sql(statement).param("id", id).param("now", Timestamp.from(clock.instant())).update() == 1) {
                recordState(id);
                audit.record(id, actor, action);
            }
        }));
    }

    private void recordState(UUID id) {
        removals.record(id, KIND, id, jdbc.sql("""
                        SELECT suspended_at::text, past_suspensions::text, retention_days FROM organization WHERE id = ?
                        """).param(id).query(State.class).single());
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean repeat(Removal removal) {
        var state = removals.state(removal, State.class);
        return jdbc.sql("""
                        UPDATE organization o SET suspended_at = s.suspended_at, past_suspensions = s.past_suspensions, retention_days = s.retention_days
                        FROM (SELECT CAST(:suspended AS timestamptz) AS suspended_at, CAST(:past AS tstzmultirange) AS past_suspensions,
                                     CAST(:days AS integer) AS retention_days) s
                        WHERE o.id = :id AND (o.suspended_at, o.past_suspensions, o.retention_days)
                            IS DISTINCT FROM (s.suspended_at, s.past_suspensions, s.retention_days)
                        """)
                .param("suspended", state.suspendedAt()).param("past", state.pastSuspensions()).param("days", state.retentionDays())
                .param("id", removal.subject()).update() == 1;
    }

    Optional<Membership> membership(UUID organizationId, UUID userId) {
        return Tenant.callAs(organizationId, () -> transaction.execute(status ->
                members.findById(new Member.Key(organizationId, userId))
                        .map(member -> new Membership(organizations.findById(organizationId).orElseThrow().toView(),
                                member.getRole(), member.isAllEntities()))));
    }
}

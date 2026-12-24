package com.utp.organization.internal;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.utp.audit.Audit;
import com.utp.organization.CurrentMember;
import com.utp.organization.IdentityProvider;
import com.utp.organization.Role;
import com.utp.organization.Tenant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class OrganizationService {

    record Membership(OrganizationView organization, Role role, boolean allEntities) {
    }

    private final OrganizationRepository organizations;
    private final MemberRepository members;
    private final IdentityProvider identities;
    private final Audit audit;
    private final TransactionTemplate transaction;
    private final Clock clock;

    OrganizationService(OrganizationRepository organizations, MemberRepository members, IdentityProvider identities,
            Audit audit, TransactionTemplate transaction, Clock clock) {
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
            var admin = identities.addToOrganization(id, email, firstName, lastName);
            identities.requireSecondFactor(admin);
            return Tenant.callAs(id, () -> transaction.execute(status -> {
                var organization = organizations.saveAndFlush(new Organization(id, name, timeZone, clock.instant()));
                members.save(new Member(id, admin, Role.ADMIN, true));
                audit.record(id, actor, "ORGANIZATION_CREATED");
                return organization.toView();
            }));
        } catch (RuntimeException e) {
            // The two systems share no transaction, so undo the first step by hand.
            identities.deleteOrganization(id);
            throw e;
        }
    }

    List<OrganizationView> all() {
        return transaction.execute(status ->
                organizations.findAllByOrderByName().stream().map(Organization::toView).toList());
    }

    OrganizationView current() {
        return transaction.execute(status -> organizations.findById(Tenant.id()).orElseThrow().toView());
    }

    OrganizationView update(String name, ZoneId timeZone, Integer retentionDays) {
        return transaction.execute(status -> {
            var organization = organizations.findById(Tenant.id()).orElseThrow();
            organization.update(name, timeZone, retentionDays);
            audit.record(Tenant.id(), CurrentMember.get().userId(), "ORGANIZATION_UPDATED");
            return organization.toView();
        });
    }

    Optional<Membership> membership(UUID organizationId, UUID userId) {
        return Tenant.callAs(organizationId, () -> transaction.execute(status ->
                members.findById(new Member.Key(organizationId, userId))
                        .map(member -> new Membership(organizations.findById(organizationId).orElseThrow().toView(),
                                member.getRole(), member.isAllEntities()))));
    }
}

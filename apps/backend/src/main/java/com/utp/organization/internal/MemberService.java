package com.utp.organization.internal;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.utp.audit.Audit;
import com.utp.organization.CurrentMember;
import com.utp.organization.IdentityProvider;
import com.utp.organization.MemberAccess;
import com.utp.organization.NotFoundException;
import com.utp.organization.Role;
import com.utp.organization.Tenant;
import com.utp.organization.internal.MemberController.MemberChanges;
import com.utp.organization.internal.MemberController.MemberView;
import com.utp.organization.internal.MemberController.NewMember;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Calls Keycloak outside database transactions, so a slow answer does not hold a connection. */
@Service
class MemberService {

    private final MemberRepository members;
    private final IdentityProvider identities;
    private final Audit audit;
    private final TransactionTemplate transaction;
    private final OrganizationRepository organizations;
    private final Invitations invitations;
    private final MemberAccess access;

    MemberService(MemberRepository members, IdentityProvider identities, Audit audit, TransactionTemplate transaction,
            OrganizationRepository organizations, Invitations invitations, MemberAccess access) {
        this.access = access;
        this.organizations = organizations;
        this.invitations = invitations;
        this.members = members;
        this.identities = identities;
        this.audit = audit;
        this.transaction = transaction;
    }

    List<MemberView> all() {
        var people = identities.members(Tenant.id()).stream()
                .collect(Collectors.toMap(IdentityProvider.Person::id, Function.identity()));
        return transaction.execute(status -> members.findAll()).stream()
                .map(member -> view(member, people.get(member.getUserId()))).toList();
    }

    /** @param person null for someone invited, and for a member whom Keycloak does not know */
    private static MemberView view(Member member, IdentityProvider.Person person) {
        var name = member.isInvited() ? member.getInvitedName() : person == null ? "" : person.name();
        var email = member.isInvited() ? member.getInvitedEmail() : person == null ? "" : person.email();
        return new MemberView(member.getUserId(), name, email, member.getRole(), member.isAllEntities(),
                member.wantsAlertEmails(), member.getInvitedUntil());
    }

    MemberView add(NewMember request) {
        var organization = transaction.execute(status -> organizations.findById(Tenant.id()).orElseThrow().toView());
        var invitation = invitations.send(organization.name(), request.email(), request.firstName(), request.lastName(),
                request.role(), request.allEntities());
        return view(transaction.execute(status -> {
            var member = invitations.save(invitation);
            record("MEMBER_INVITED");
            return member;
        }), null);
    }

    void change(UUID userId, MemberChanges changes) {
        // Of someone invited it is required when they accept.
        if (changes.role() == Role.ADMIN && !find(userId).isInvited()) {
            identities.requireSecondFactor(userId);
        }
        transaction.executeWithoutResult(status -> {
            access.lock();
            var member = find(userId);
            if (changes.role() != null && changes.role() != Role.ADMIN) {
                requireAnotherAdministrator(member);
            }
            member.change(changes.role(), changes.allEntities());
            if (changes.alertEmails() != null) {
                if (changes.alertEmails() && !member.getRole().permissions().contains("alerts:read")) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This role cannot see alerts");
                }
                member.setAlertEmails(changes.alertEmails());
            }
            members.flush();
            access.record(personId(member));
            record("MEMBER_CHANGED");
        });
    }

    boolean wantsAlertEmails() {
        return transaction.execute(status -> find(CurrentMember.get().userId()).wantsAlertEmails());
    }

    void setAlertEmails(boolean wanted) {
        transaction.executeWithoutResult(status -> find(CurrentMember.get().userId()).setAlertEmails(wanted));
    }

    void remove(UUID userId) {
        var person = transaction.execute(status -> {
            access.lock();
            var member = find(userId);
            requireAnotherAdministrator(member);
            members.delete(member);
            members.flush();
            access.record(personId(member));
            record(member.isInvited() ? "INVITATION_WITHDRAWN" : "MEMBER_REMOVED");
            return personId(member);
        });
        // Access already ended with the row above. This only tidies what Keycloak asserts.
        identities.removeFromOrganization(Tenant.id(), person);
    }

    private static UUID personId(Member member) {
        return member.isInvited() ? member.getInvitedPersonId() : member.getUserId();
    }

    private Member find(UUID userId) {
        return transaction.execute(status -> members.findById(new Member.Key(Tenant.id(), userId)))
                .orElseThrow(() -> new NotFoundException(userId));
    }

    private void requireAnotherAdministrator(Member member) {
        if (!member.isInvited() && member.getRole() == Role.ADMIN
                && members.findByRoleAndInvitedUntilIsNull(Role.ADMIN).size() == 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An organization needs at least one administrator");
        }
    }

    private void record(String action) {
        audit.record(Tenant.id(), CurrentMember.get().userId(), action);
    }
}

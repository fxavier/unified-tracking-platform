package com.utp.organization.internal;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.utp.audit.Audit;
import com.utp.organization.CurrentMember;
import com.utp.organization.IdentityProvider;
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

    MemberService(MemberRepository members, IdentityProvider identities, Audit audit, TransactionTemplate transaction) {
        this.members = members;
        this.identities = identities;
        this.audit = audit;
        this.transaction = transaction;
    }

    List<MemberView> all() {
        var people = identities.members(Tenant.id()).stream()
                .collect(Collectors.toMap(IdentityProvider.Person::id, Function.identity()));
        return transaction.execute(status -> members.findAll()).stream().map(member -> {
            var person = people.get(member.getUserId());
            return new MemberView(member.getUserId(), person == null ? "" : person.name(),
                    person == null ? "" : person.email(), member.getRole(), member.isAllEntities(),
                    member.wantsAlertEmails());
        }).toList();
    }

    MemberView add(NewMember request) {
        var userId = identities.addToOrganization(Tenant.id(), request.email(), request.firstName(), request.lastName());
        if (request.role() == Role.ADMIN) {
            identities.requireSecondFactor(userId);
        }
        var allEntities = request.allEntities() || request.role() == Role.ADMIN;
        transaction.executeWithoutResult(status -> {
            var key = new Member.Key(Tenant.id(), userId);
            if (members.existsById(key)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Already a member");
            }
            members.saveAndFlush(new Member(Tenant.id(), userId, request.role(), allEntities));
            record("MEMBER_ADDED");
        });
        return new MemberView(userId, request.firstName() + " " + request.lastName(), request.email(), request.role(), allEntities,
                request.role().wantsAlertEmails(null));
    }

    void change(UUID userId, MemberChanges changes) {
        if (changes.role() == Role.ADMIN) {
            find(userId);
            identities.requireSecondFactor(userId);
        }
        transaction.executeWithoutResult(status -> {
            // Locks the administrators before the member is read, so that changes run one after another and two at
            // once cannot combine into what neither asked for.
            members.findByRole(Role.ADMIN);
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
        transaction.executeWithoutResult(status -> {
            var member = find(userId);
            requireAnotherAdministrator(member);
            members.delete(member);
            record("MEMBER_REMOVED");
        });
        // Access already ended with the row above. This only tidies what Keycloak asserts.
        identities.removeFromOrganization(Tenant.id(), userId);
    }

    private Member find(UUID userId) {
        return transaction.execute(status -> members.findById(new Member.Key(Tenant.id(), userId)))
                .orElseThrow(() -> new NotFoundException(userId));
    }

    private void requireAnotherAdministrator(Member member) {
        // Locks the administrators, so that two of them cannot remove each other at the same time.
        if (member.getRole() == Role.ADMIN && members.findByRole(Role.ADMIN).size() == 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An organization needs at least one administrator");
        }
    }

    private void record(String action) {
        audit.record(Tenant.id(), CurrentMember.get().userId(), action);
    }
}

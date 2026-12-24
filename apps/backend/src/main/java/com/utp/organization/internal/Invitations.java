package com.utp.organization.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.UUID;

import com.utp.audit.Audit;
import com.utp.audit.ExpiringData;
import com.utp.organization.IdentityProvider;
import com.utp.organization.Role;
import com.utp.organization.Tenant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Asks people to join the current organization (ADR-0021). Nothing that an administrator can see may depend on whether
 * the person has an account already. Like {@link MemberService}, it calls Keycloak outside database transactions.
 */
@Service
class Invitations {

    static final Duration VALID_FOR = Duration.ofDays(7);

    /**
     * Who is asked, and what they will be.
     *
     * @param key accepts without a question; null if the person has to be asked
     */
    record Invitation(UUID personId, String key, String email, String name, Role role, boolean allEntities) {
    }

    /** What the invited person sees. */
    record View(UUID organizationId, String organizationName, Role role) {
    }

    private final MemberRepository members;
    private final OrganizationRepository organizations;
    private final IdentityProvider identities;
    private final Audit audit;
    private final TransactionTemplate transaction;
    private final JdbcClient jdbc;
    private final JavaMailSender mail;
    private final Clock clock;
    private final String from;
    private final String publicUrl;

    Invitations(MemberRepository members, OrganizationRepository organizations, IdentityProvider identities, Audit audit,
            TransactionTemplate transaction, JdbcClient jdbc, JavaMailSender mail, Clock clock,
            @Value("${utp.mail-from}") String from, @Value("${utp.public-url}") String publicUrl) {
        this.members = members;
        this.organizations = organizations;
        this.identities = identities;
        this.audit = audit;
        this.transaction = transaction;
        this.jdbc = jdbc;
        this.mail = mail;
        this.clock = clock;
        this.from = from;
        this.publicUrl = publicUrl;
    }

    /** Sends the email. It comes before {@link #save}, so that an invitation nobody was told about is never stored. */
    Invitation send(String organizationName, String email, String firstName, String lastName, Role role, boolean allEntities) {
        var account = identities.account(email, firstName, lastName);
        boolean answersByLink = transaction.execute(status -> {
            requireNoMember(account.id());
            // The email that sets a password asks nothing, so it answers only for the invitation that made the account.
            return account.withoutPassword() && (account.created()
                    || members.findByInvitedPersonId(account.id()).map(Member::getInvitationKey).isPresent());
        });
        if (account.created()) {
            identities.addToOrganization(Tenant.id(), account.id());
            if (role == Role.ADMIN) {
                identities.requireSecondFactor(account.id());
            }
        }
        var key = answersByLink ? UUID.randomUUID().toString() : null;
        var link = publicUrl + "?invitation=" + Tenant.id();
        if (account.withoutPassword()) {
            identities.sendPasswordLink(account.id(), key == null ? link : link + "&key=" + key);
        } else {
            try {
                mail.send(message(organizationName, email, link));
            } catch (MailException e) {
                // Only the kind of failure: a mail server's message may quote the address, and this one is logged.
                throw new IllegalStateException("The invitation was not sent: " + e.getClass().getSimpleName());
            }
        }
        return new Invitation(account.id(), key, email, firstName + " " + lastName, role,
                allEntities || role == Role.ADMIN);
    }

    /** Within the caller's transaction. Someone who was invited before keeps that invitation, with its entities. */
    Member save(Invitation invitation) {
        lockOrganization();
        requireNoMember(invitation.personId());
        var member = members.findByInvitedPersonId(invitation.personId())
                .orElseGet(() -> new Member(Tenant.id(), UUID.randomUUID(), invitation.role(), invitation.allEntities()));
        member.invite(invitation, clock.instant().plus(VALID_FOR));
        return members.saveAndFlush(member);
    }

    private void requireNoMember(UUID personId) {
        if (members.existsById(new Member.Key(Tenant.id(), personId))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Already a member");
        }
    }

    Optional<View> find(UUID organizationId, UUID personId) {
        return Tenant.callAs(organizationId, () -> transaction.execute(status -> open(personId).map(member ->
                new View(organizationId, organizations.findById(organizationId).orElseThrow().toView().name(), member.getRole()))));
    }

    /** @param key from the link that the person opened, or null when they were asked and agreed */
    void accept(UUID organizationId, UUID personId, String key) {
        Tenant.runAs(organizationId, () -> {
            var role = transaction.execute(status -> answered(personId, key).map(Member::getRole)).orElse(null);
            // Before they become a member, so that a failure leaves an invitation that can be accepted again.
            if (role != null) {
                identities.addToOrganization(organizationId, personId);
            }
            if (role == Role.ADMIN) {
                identities.requireSecondFactor(personId);
            }
            var member = transaction.execute(status -> {
                lockOrganization();
                var invited = answered(personId, key);
                if (invited.isEmpty()) {
                    return members.existsById(new Member.Key(organizationId, personId));
                }
                if (invited.get().getRole() == Role.ADMIN && role != Role.ADMIN) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "The invitation has changed");
                }
                jdbc.sql("""
                                UPDATE member SET user_id = invited_person_id, invited_person_id = NULL, invited_email = NULL,
                                    invited_name = NULL, invited_until = NULL, invitation_key = NULL
                                WHERE invited_person_id = ?
                                """).param(personId).update();
                audit.record(organizationId, personId, "INVITATION_ACCEPTED");
                return true;
            });
            if (!member) {
                if (role != null) {
                    // Withdrawn meanwhile.
                    identities.removeFromOrganization(organizationId, personId);
                }
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
        });
    }

    /** Without an invitation this changes nothing. */
    void refuse(UUID organizationId, UUID personId) {
        Tenant.runAs(organizationId, () -> {
            boolean refused = transaction.execute(status -> {
                lockOrganization();
                var invited = members.findByInvitedPersonId(personId);
                invited.ifPresent(member -> {
                    members.delete(member);
                    // Without the person, whose identifier the organization has never seen.
                    audit.record(organizationId, null, "INVITATION_REFUSED");
                });
                return invited.isPresent();
            });
            if (refused) {
                identities.removeFromOrganization(organizationId, personId);
            }
        });
    }

    private Optional<Member> answered(UUID personId, String key) {
        var invited = open(personId);
        if (key != null && invited.isPresent() && !key.equals(invited.get().getInvitationKey())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The person has to be asked");
        }
        return invited;
    }

    private Optional<Member> open(UUID personId) {
        return members.findByInvitedPersonId(personId).filter(member -> member.getInvitedUntil().isAfter(clock.instant()));
    }

    /**
     * Taken before a member is read, so that changes, removals and acceptances run one after another: two at once can
     * neither leave no administrator nor combine into what neither asked for. One lock for all of them cannot deadlock,
     * and this strength lets rows that refer to the organization be added meanwhile.
     */
    void lockOrganization() {
        jdbc.sql("SELECT id FROM organization WHERE id = ? FOR NO KEY UPDATE").param(Tenant.id()).query(UUID.class).optional();
    }

    private SimpleMailMessage message(String organizationName, String email, String link) {
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(email);
        message.setSubject("Convite para uma organização no UTP");
        message.setText("""
                Tem um convite para se juntar à organização "%s" no UTP.

                Ver o convite, para o aceitar ou recusar: %s

                O convite é válido até %s. Enquanto não o aceitar, a organização não vê o seu nome nem outros dados da \
                sua conta. Se não conhece esta organização, ignore este email.
                """.formatted(organizationName.replaceAll("\\p{Cntrl}+", " "), link,
                DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneId.of("Africa/Maputo")).format(clock.instant().plus(VALID_FOR))));
        return message;
    }

    @Configuration
    static class Retention {

        /** An expired invitation stays visible for a while, so that it can be sent again. */
        @Bean
        ExpiringData expiredInvitations(JdbcClient jdbc) {
            return ExpiringData.rows(jdbc, "member", "invited_until < :expired");
        }
    }
}

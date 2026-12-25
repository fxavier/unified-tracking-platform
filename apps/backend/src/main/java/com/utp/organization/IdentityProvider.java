package com.utp.organization;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Who people are. Keycloak answers in production; what they may do is decided by UTP. */
public interface IdentityProvider {

    /**
     * A first or last name that Keycloak accepts. UTP refuses the others itself: Keycloak sees a name only when it
     * creates an account, so its refusal would tell an administrator that an address has none.
     */
    String PERSON_NAME = "[^<>&\"\\v$%!#?§;*~/\\\\|^=\\[\\]{}()\\p{Cntrl}]{1,255}";

    record Person(UUID id, String email, String name) {
    }

    /**
     * @param created         whether it did not exist before
     * @param withoutPassword whether nobody can have signed in with it yet
     */
    record Account(UUID id, boolean created, boolean withoutPassword) {
    }

    /** @return the identifier that both sides use for the organization */
    UUID createOrganization(String name);

    /** Refuses a name that another organization has. Repeating a rename changes nothing. */
    void renameOrganization(UUID organizationId, String name);

    void deleteOrganization(UUID organizationId);

    /** Finds the account with this email, which stays as it is, or creates one. Tells the person nothing. */
    Account account(String email, String firstName, String lastName);

    /** Sends an email with which the person sets their password and then continues to an address in the web app. */
    void sendPasswordLink(UUID userId, String continueTo);

    /** Adding someone twice changes nothing. */
    void addToOrganization(UUID organizationId, UUID userId);

    void removeFromOrganization(UUID organizationId, UUID userId);

    /** Makes the person set up a second factor at the next sign-in, unless they already have one. */
    void requireSecondFactor(UUID userId);

    /** Everybody has to sign in again. */
    void endAllSessions();

    List<Person> members(UUID organizationId);

    Optional<Person> find(UUID userId);
}

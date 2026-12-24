package com.utp.organization;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Who people are. Keycloak answers in production; what they may do is decided by UTP. */
public interface IdentityProvider {

    record Person(UUID id, String email, String name) {
    }

    /** @return the identifier that both sides use for the organization */
    UUID createOrganization(String name);

    /** Refuses a name that another organization has. Repeating a rename changes nothing. */
    void renameOrganization(UUID organizationId, String name);

    void deleteOrganization(UUID organizationId);

    /** Finds the person by email, or creates and invites them, and adds them to the organization. */
    UUID addToOrganization(UUID organizationId, String email, String firstName, String lastName);

    void removeFromOrganization(UUID organizationId, UUID userId);

    /** Makes the person set up a second factor at the next sign-in, unless they already have one. */
    void requireSecondFactor(UUID userId);

    List<Person> members(UUID organizationId);

    Optional<Person> find(UUID userId);
}

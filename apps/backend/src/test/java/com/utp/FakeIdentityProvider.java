package com.utp;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.utp.organization.IdentityProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** People and organizations in memory, in place of Keycloak. */
class FakeIdentityProvider implements IdentityProvider {

    final Map<UUID, String> organizations = new HashMap<>();
    final Map<UUID, Person> people = new HashMap<>();
    final Map<UUID, Set<UUID>> memberships = new HashMap<>();
    final Set<UUID> withSecondFactor = new HashSet<>();
    /** What happens between a rename in Keycloak and its answer. */
    volatile Runnable afterRename = () -> { };

    @Override
    public synchronized UUID createOrganization(String name) {
        if (organizations.containsValue(name)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        var id = UUID.randomUUID();
        organizations.put(id, name);
        return id;
    }

    @Override
    public void renameOrganization(UUID organizationId, String name) {
        rename(organizationId, name);
        afterRename.run();
    }

    private synchronized void rename(UUID organizationId, String name) {
        if (organizations.entrySet().stream().anyMatch(other -> other.getValue().equals(name) && !other.getKey().equals(organizationId))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An organization with this name already exists");
        }
        organizations.put(organizationId, name);
    }

    @Override
    public synchronized void deleteOrganization(UUID organizationId) {
        organizations.remove(organizationId);
    }

    @Override
    public synchronized UUID addToOrganization(UUID organizationId, String email, String firstName, String lastName) {
        var person = byEmail(email).orElseGet(() -> new Person(UUID.randomUUID(), email, firstName + " " + lastName));
        people.put(person.id(), person);
        memberships.computeIfAbsent(person.id(), id -> new HashSet<>()).add(organizationId);
        return person.id();
    }

    @Override
    public synchronized void removeFromOrganization(UUID organizationId, UUID userId) {
        memberships.getOrDefault(userId, new HashSet<>()).remove(organizationId);
    }

    @Override
    public synchronized void requireSecondFactor(UUID userId) {
        withSecondFactor.add(userId);
    }

    @Override
    public synchronized List<Person> members(UUID organizationId) {
        return people.values().stream()
                .filter(person -> memberships.getOrDefault(person.id(), Set.of()).contains(organizationId)).toList();
    }

    @Override
    public synchronized Optional<Person> find(UUID userId) {
        return Optional.ofNullable(people.get(userId));
    }

    synchronized Optional<Person> byEmail(String email) {
        return people.values().stream().filter(person -> person.email().equals(email)).findFirst();
    }
}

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
    final Set<UUID> withoutPassword = new HashSet<>();
    /** Where the link to set a password leads afterwards, for each person who was sent one. */
    final Map<UUID, String> passwordLinks = new HashMap<>();
    /** Keycloak or its mail server is down when people are looked up, created or sent a link. */
    volatile boolean down;
    /** How often everybody was signed out. */
    volatile int sessionsEnded;
    /** What happens just after someone was added to an organization. */
    volatile Runnable afterAdding = () -> { };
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
    public synchronized Account account(String email, String firstName, String lastName) {
        requireUp();
        var existing = byEmail(email);
        if (existing.isPresent()) {
            return new Account(existing.get().id(), false, withoutPassword.contains(existing.get().id()));
        }
        var person = new Person(UUID.randomUUID(), email, firstName + " " + lastName);
        people.put(person.id(), person);
        withoutPassword.add(person.id());
        return new Account(person.id(), true, true);
    }

    @Override
    public synchronized void sendPasswordLink(UUID userId, String continueTo) {
        requireUp();
        passwordLinks.put(userId, continueTo);
    }

    @Override
    public void addToOrganization(UUID organizationId, UUID userId) {
        requireUp();
        synchronized (this) {
            memberships.computeIfAbsent(userId, id -> new HashSet<>()).add(organizationId);
        }
        afterAdding.run();
    }

    private void requireUp() {
        if (down) {
            throw new IllegalStateException("Keycloak is down");
        }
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
    public void endAllSessions() {
        requireUp();
        sessionsEnded++;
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
        return people.values().stream().filter(person -> person.email().equalsIgnoreCase(email)).findFirst();
    }
}

package com.utp.organization;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * The organization on whose behalf the current thread works. Every transaction started inside
 * {@link #runAs} sees only that organization's rows; a transaction started outside sees none.
 */
public final class Tenant {

    private static final ScopedValue<UUID> CURRENT = ScopedValue.newInstance();

    private Tenant() {
    }

    public static <T> T callAs(UUID organizationId, Supplier<T> work) {
        return ScopedValue.where(CURRENT, organizationId).call(work::get);
    }

    public static void runAs(UUID organizationId, Runnable work) {
        ScopedValue.where(CURRENT, organizationId).run(work);
    }

    public static UUID id() {
        return CURRENT.orElseThrow(() -> new IllegalStateException("No organization is selected"));
    }

    static Optional<UUID> current() {
        return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
    }
}

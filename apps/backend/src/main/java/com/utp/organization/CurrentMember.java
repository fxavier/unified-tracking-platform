package com.utp.organization;

import java.util.Set;
import java.util.UUID;

/** The person making the current request: a member, or someone from UTP's staff while they have support access. */
public record CurrentMember(UUID userId, Set<String> permissions, boolean allEntities) {

    private static final ScopedValue<CurrentMember> CURRENT = ScopedValue.newInstance();

    public static CurrentMember get() {
        return CURRENT.orElseThrow(() -> new IllegalStateException("No member is signed in"));
    }

    /** Used by the request filter only. */
    public void run(Runnable work) {
        ScopedValue.where(CURRENT, this).run(work);
    }
}

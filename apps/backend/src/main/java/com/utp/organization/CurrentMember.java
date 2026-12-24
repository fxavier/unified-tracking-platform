package com.utp.organization;

import java.util.UUID;

/** The member making the current request. */
public record CurrentMember(UUID userId, Role role, boolean allEntities) {

    private static final ScopedValue<CurrentMember> CURRENT = ScopedValue.newInstance();

    public static CurrentMember get() {
        return CURRENT.orElseThrow(() -> new IllegalStateException("No member is signed in"));
    }

    /** Used by the request filter only. */
    public void run(Runnable work) {
        ScopedValue.where(CURRENT, this).run(work);
    }
}

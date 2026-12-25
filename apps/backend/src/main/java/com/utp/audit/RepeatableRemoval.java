package com.utp.audit;

/** Implemented by whatever records a kind of removal, to do it again in a restored database (ADR-0022). */
public interface RepeatableRemoval {

    String kind();

    /**
     * Brings the subject to its recorded state, in a transaction of its organization. It leaves alone what does not exist
     * or is so already, because this runs again after a failure.
     *
     * @return whether anything changed
     */
    boolean repeat(Removal removal);
}

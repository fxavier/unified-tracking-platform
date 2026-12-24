package com.utp.tracking;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.utp.audit.Audit;
import com.utp.audit.Purpose;
import com.utp.fleet.EntityAccess;
import com.utp.organization.CurrentMember;
import com.utp.organization.Tenant;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The one gate in front of everything that reveals where an entity has been: history, trips and exports. */
@Component
public class HistoryRequests {

    /** Of positions one by one. Reports made from them may cover more. */
    public static final Duration LONGEST_HISTORY = Duration.ofDays(7);

    private final EntityAccess access;
    private final Audit audit;

    HistoryRequests(EntityAccess access, Audit audit) {
        this.access = access;
        this.audit = audit;
    }

    @Transactional
    public void authorize(String action, UUID entityId, Instant from, Instant to, Purpose purpose, Duration longest) {
        access.requireVisible(entityId);
        record(CurrentMember.get().userId(), action, entityId, from, to, purpose, longest);
    }

    /** For someone whose right to the entity the caller has checked. */
    @Transactional
    public void record(UUID actor, String action, UUID entityId, Instant from, Instant to, Purpose purpose, Duration longest) {
        if (!from.isBefore(to) || Duration.between(from, to).compareTo(longest) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The period must end after it starts and cover at most " + longest.toDays() + " days");
        }
        audit.recordView(Tenant.id(), actor, action, entityId, from, to, purpose);
    }
}

package com.utp.organization.internal;

import java.sql.SQLException;

import com.utp.audit.Audit;
import com.utp.organization.CurrentMember;
import com.utp.organization.NotFoundException;
import com.utp.organization.Tenant;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(0)
class ApiErrors {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String EXCLUSION_VIOLATION = "23P01";

    private final Audit audit;

    ApiErrors(Audit audit) {
        this.audit = audit;
    }

    /**
     * Row-level security hides other organizations' data completely, so UTP cannot tell a foreign identifier from one
     * that never existed. It records both.
     */
    @ExceptionHandler
    ProblemDetail notFound(NotFoundException e) {
        audit.record(Tenant.id(), CurrentMember.get().userId(), "NOT_FOUND", e.id());
        return e.getBody();
    }

    /** The database enforces uniqueness and overlaps, so concurrent requests cannot slip past a check in the code. */
    @ExceptionHandler
    ProblemDetail conflict(DataIntegrityViolationException e) {
        var state = e.getMostSpecificCause() instanceof SQLException cause ? cause.getSQLState() : null;
        if (UNIQUE_VIOLATION.equals(state) || EXCLUSION_VIOLATION.equals(state)) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Conflicts with existing data");
        }
        throw e;
    }
}

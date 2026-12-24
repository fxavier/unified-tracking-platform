package com.utp.organization.internal;

import com.utp.audit.Audit;
import com.utp.organization.CurrentMember;
import com.utp.organization.NotFoundException;
import com.utp.organization.Tenant;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Row-level security hides other organizations' data completely, so UTP cannot tell a foreign identifier from one
 * that never existed. It records both.
 */
@RestControllerAdvice
@Order(0)
class NotFoundAuditor {

    private final Audit audit;

    NotFoundAuditor(Audit audit) {
        this.audit = audit;
    }

    @ExceptionHandler
    ProblemDetail handle(NotFoundException e) {
        audit.record(Tenant.id(), CurrentMember.get().userId(), "NOT_FOUND", e.id());
        return e.getBody();
    }
}

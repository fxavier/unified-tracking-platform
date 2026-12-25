package com.utp;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The server logs every failure that ends a request. What a mail server or Keycloak answered may quote an email address,
 * so of such a failure only its kind, the kind of its cause and its place get that far. The answer to the request is the same.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class PrivateFailures extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (ServletException | RuntimeException e) {
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                if (cause instanceof MailException || cause instanceof RestClientException) {
                    throw withoutMessage(cause);
                }
            }
            throw e;
        }
    }

    private static IllegalStateException withoutMessage(Throwable failure) {
        var status = failure instanceof RestClientResponseException answer ? " " + answer.getStatusCode().value() : "";
        var cause = failure.getCause() == null ? "" : ", caused by " + failure.getCause().getClass().getSimpleName();
        var safe = new IllegalStateException("Another system failed: " + failure.getClass().getSimpleName() + status + cause);
        safe.setStackTrace(failure.getStackTrace());
        return safe;
    }
}

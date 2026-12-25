package com.utp.organization;

import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Sends every email of UTP. What a mail server answers may quote the address, and Spring logs a failure itself when the
 * transaction around it cannot be undone either, so that answer goes no further than here.
 */
@Component
public class Emails {

    /** Its message is only the kind of failure, which may be logged. */
    public static final class NotSent extends RuntimeException {

        private NotSent(MailException failure) {
            super(failure.getClass().getSimpleName()
                    + (failure.getCause() == null ? "" : ", caused by " + failure.getCause().getClass().getSimpleName()));
        }
    }

    private final JavaMailSender mail;

    Emails(JavaMailSender mail) {
        this.mail = mail;
    }

    public void send(SimpleMailMessage message) {
        try {
            mail.send(message);
        } catch (MailException e) {
            throw new NotSent(e);
        }
    }
}
